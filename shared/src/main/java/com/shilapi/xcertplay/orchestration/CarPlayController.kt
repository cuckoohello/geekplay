package com.shilapi.xcertplay.orchestration

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.airplay.AirPlayAudioAdvertisement
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayContact
import com.shilapi.xcertplay.airplay.AirPlayDeviceInfo
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayMediaHandler
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.hud.AmapHudBroadcastBridge
import com.shilapi.xcertplay.iap2.message.Iap2NowPlayingAccumulator
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnosticEvent
import com.shilapi.xcertplay.iap2.message.Iap2PhoneDiagnostics
import com.shilapi.xcertplay.iap2.session.Iap2FileTransferReceiver
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.iap2.session.Iap2TransferredArtwork
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.media.CarPlayArtwork
import com.shilapi.xcertplay.media.CarPlayNowPlayingSnapshot
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.LocalMfiAuthenticationClient
import com.shilapi.xcertplay.network.CarPlayBonjour
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessBluetoothBackend
import com.shilapi.xcertplay.network.WirelessBluetoothBackendResolver
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothException
import com.shilapi.xcertplay.network.WirelessBluetoothFailureKind
import com.shilapi.xcertplay.network.diagnosticSummary
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2WirelessCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.Iap2LocationRequest
import com.shilapi.xcertplay.transport.Iap2UsbMuxHost
import com.shilapi.xcertplay.transport.Iap2UsbSession
import com.shilapi.xcertplay.transport.Iap2WiredCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2WiredControlClient
import com.shilapi.xcertplay.transport.Iap2WiredControlTerminal
import com.shilapi.xcertplay.transport.Iap2WirelessControlClient
import com.shilapi.xcertplay.transport.Iap2WirelessIdentification
import com.shilapi.xcertplay.transport.IphoneCarPlayConfiguration
import com.shilapi.xcertplay.transport.IphoneUsbException
import com.shilapi.xcertplay.transport.IphoneUsbHost
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.LockdownCarKitClient
import com.shilapi.xcertplay.transport.LockdownPairingClient
import com.shilapi.xcertplay.transport.LockdownPairRecord
import com.shilapi.xcertplay.transport.NcmFunctionDiscovery
import com.shilapi.xcertplay.transport.NcmUsbBridge
import com.shilapi.xcertplay.vehicle.E01VehicleStatusProvider
import java.io.Closeable
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed class CarPlayStatus {
    data object DiscoveringMfi : CarPlayStatus()
    data object MfiReady : CarPlayStatus()
    data object DiscoveringIphone : CarPlayStatus()
    data object WaitingForIphone : CarPlayStatus()
    data object RequestingIphonePermission : CarPlayStatus()
    data object WaitingForReenumeration : CarPlayStatus()
    data object SelectingConfiguration : CarPlayStatus()
    data object OpeningDataPaths : CarPlayStatus()
    data object Pairing : CarPlayStatus()
    data object ConnectingControl : CarPlayStatus()
    data object AttachingNetwork : CarPlayStatus()
    data object RunningControl : CarPlayStatus()
    data object ControlEnded : CarPlayStatus()
    data object WaitingForWirelessSpp : CarPlayStatus()
    data object RunningWirelessControl : CarPlayStatus()
    data class Failed(
        val message: String,
        val wirelessBackend: WirelessBluetoothBackendType? = null,
        val wirelessFailure: WirelessBluetoothFailureKind? = null,
        val networkBlocker: com.shilapi.xcertplay.network.WirelessNetworkBlocker? = null,
    ) : CarPlayStatus()
}

/**
 * Wires the complete CarPlay path: local MFi authentication, wired USB/NCM or wireless SPP/Wi-Fi
 * bring-up, iAP2 control, and the AirPlay media/input sessions.
 *
 * All blocking USB work runs on one worker executor. Status callbacks are delivered on the
 * main thread. This class is the integration seam only and is not evidence of hardware operation.
 */
class CarPlayController(
    context: Context,
    private val config: CarPlayRuntimeConfig,
    private val airPlayConfig: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    listener: AirPlaySessionListener,
    private val media: AirPlayMediaHandler,
    reportStatus: (CarPlayStatus) -> Unit,
    private val loadPairRecord: () -> LockdownPairRecord? = { null },
    private val savePairRecord: (LockdownPairRecord) -> Unit = {},
    private val clearPairRecord: () -> Unit = {},
    private val locationProvider: Iap2LocationProvider? = null,
    private val onPhoneDiagnostic: (Iap2PhoneDiagnosticEvent) -> Unit = {},
    private val onAudioAdvertisement: (AirPlayAudioAdvertisement) -> Unit = {},
) : Closeable {
    init {
        require(!config.locationReportingEnabled || locationProvider != null) {
            "A location provider is required when location reporting is enabled"
        }
    }

    private enum class Phase { IDLE, MFI, IPHONE, REENUMERATION, DATAPATHS, CONTROL }

    private val appContext = context.applicationContext
    private val headUnitCapabilities = HeadUnitCapabilityResolver.read(appContext)
    private val isGkui = headUnitCapabilities.isGkui
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val iphoneHost = IphoneUsbHost(
        appContext,
        usbManager,
        if (config.iphoneDevices.isNotEmpty()) {
            IphoneUsbMatcher(config.iphoneDevices)
        } else {
            IphoneUsbMatcher.appleVendor()
        },
    )
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val tunnelExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val touchExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hudBridge =
        if (config.hudEnabled) {
            AmapHudBroadcastBridge(appContext) { message -> debugLog(message) }
        } else {
            null
        }
    private val hostId = UUID.randomUUID().toString().uppercase(Locale.US)
    private val systemBuid = UUID.randomUUID().toString().uppercase(Locale.US)
    private val lifecycleLock = Any()
    @Volatile private var uiListener: AirPlaySessionListener? = listener
    @Volatile private var uiStatusReporter: ((CarPlayStatus) -> Unit)? = reportStatus
    private val permissionGrant = AtomicBoolean(false)
    private val availabilityPollGeneration = AtomicInteger(0)
    private var permissionPollGeneration = 0
    private var reenumerationAttempts = 0
    private var lastReportedStatus: CarPlayStatus? = null

    @Volatile private var closed = false
    @Volatile private var phase = Phase.IDLE
    @Volatile private var mfiSession: MfiSession? = null
    @Volatile private var mux: Iap2UsbMuxHost? = null
    @Volatile private var csm: Iap2Session? = null
    @Volatile private var activeSession: AirPlaySession? = null
    @Volatile private var vpnService: CarPlayVpnService? = null
    @Volatile private var vpnBound = false
    private class WirelessRun(
        val bluetoothBackend: WirelessBluetoothBackend,
        val bluetoothProfileRelease:
            com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseExecutor?,
    ) {
        val proof = WirelessHandoffState()
        val locationRequest = Iap2LocationRequest()
        val stopped = AtomicBoolean(false)
        val bootstrapReleased = AtomicBoolean(false)
        @Volatile var bootstrapLoopFinished = false
        @Volatile var bootstrap: Iap2Session? = null
        @Volatile var tunnel: Iap2Session? = null
        @Volatile var hotspot: WirelessHotspotManager? = null
        @Volatile var bonjour: CarPlayBonjour? = null
        @Volatile var service: CarPlayVpnService? = null
        @Volatile var softApBandOverride: com.shilapi.xcertplay.network.E01SoftApBandOverride? = null
        @Volatile var p2pBandOverride: com.shilapi.xcertplay.network.E01P2pBandOverride? = null
    }
    @Volatile private var wirelessRun: WirelessRun? = null

    private var permissionCloseable: Closeable? = null
    private var attachCloseable: Closeable? = null
    private var vehicleStatusProvider: E01VehicleStatusProvider? = null
    private val nowPlaying = Iap2NowPlayingAccumulator(SystemClock::elapsedRealtime)
    private val nowPlayingLock = Any()
    private var nowPlayingSnapshot = CarPlayNowPlayingSnapshot()
    private val fileTransferReceivers = IdentityHashMap<Iap2Session, Iap2FileTransferReceiver>()
    private var vpnLatch = CountDownLatch(1)
    private val teardownComplete = CountDownLatch(1)
    private val cleanupFailed = AtomicBoolean(false)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            vpnService = (binder as CarPlayVpnService.LocalBinder).service
            vpnLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            vpnService = null
            fail(IphoneUsbException.DeviceUnavailable("CarPlay VPN service disconnected"))
        }
    }

    private val sessionListener = object : AirPlaySessionListener {
        override fun onSessionActive(session: AirPlaySession) {
            activeSession = session
            debugLog(
                "AirPlay session active controller=${session.controllerId ?: "unknown"} " +
                    "peer=${session.host}",
            )
            uiListener?.onSessionActive(session)
        }

        override fun onSessionEnded(session: AirPlaySession) {
            if (activeSession === session) activeSession = null
            hudBridge?.clear()
            debugLog("AirPlay session ended peer=${session.host}")
            uiListener?.onSessionEnded(session)
        }

        override fun onTransportError(message: String) {
            hudBridge?.clear()
            debugLog("AirPlay transport error: $message")
            uiListener?.onTransportError(message)
        }

        override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
            debugLog(
                "AirPlay device info name=${info.name} deviceId=${info.deviceId} " +
                    "wifiMac=${info.wifiMac} model=${info.model}",
            )
            uiListener?.onDeviceInfo(session, info)
        }

        override fun onHostUiRequested(session: AirPlaySession) {
            debugLog("CarPlay requested the car UI; opening the head-unit home screen")
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                debugLog("Car home screen could not open: ${it.javaClass.simpleName}")
            }
            uiListener?.onHostUiRequested(session)
        }

        override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
            debugLog(
                "AirPlay command type=$type params=${params.keys.sorted().joinToString(",")}",
            )
            uiListener?.onCommand(session, type, params)
        }

        override fun onAudioCapabilitiesAdvertised(
            session: AirPlaySession,
            advertisement: AirPlayAudioAdvertisement,
        ) {
            runCatching { onAudioAdvertisement(advertisement) }
                .onFailure { debugLog("Audio advertisement diagnostic failed", it) }
            uiListener?.onAudioCapabilitiesAdvertised(session, advertisement)
        }

        override fun onDebugLog(message: String) {
            debugLog(message)
        }
    }

    fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ) {
        uiListener = listener
        uiStatusReporter = reportStatus
        mainHandler.post {
            if (uiListener === listener) {
                lastReportedStatus?.let(reportStatus)
                listener.onNowPlaying(synchronized(nowPlayingLock) { nowPlayingSnapshot })
            }
        }
    }

    fun isClosed(): Boolean = closed

    fun hasActiveAirPlayAttachment(): Boolean = synchronized(lifecycleLock) {
        !closed && vpnService?.isAttached() == true
    }

    fun start() {
        synchronized(this) {
            if (closed) return
            if (isGkui && config.identification.vehicleStatusEnabled && vehicleStatusProvider == null) {
                vehicleStatusProvider = E01VehicleStatusProvider(::debugLog).also { it.start() }
            }
        }
        if (config.transport == CarPlayTransport.WIRELESS) {
            hudBridge?.start()
            startWireless()
            return
        }
        permissionCloseable = iphoneHost.registerPermissionReceiver(::onIphonePermission)
        attachCloseable = iphoneHost.registerAttachReceiver(::onIphoneAttached)
        hudBridge?.start()
        startMfi()
    }

    /** Reloads the local software MFi identity without restarting the app. */
    fun reconnectMfi() = synchronized(lifecycleLock) {
        if (closed) return
        closeMfiSession()
        startMfi()
    }

    /** Re-runs iPhone discovery/bring-up using the already-open MFi session. */
    fun reconnectIphone() = synchronized(lifecycleLock) {
        if (closed) return
        if (mfiSession == null) {
            startMfi()
        } else {
            startIphone()
        }
    }

    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.sendTouch(contacts) }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun sendMedia(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.sendMedia(index) }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun requestSiri(): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        if (!session.isEventChannelReady()) return false
        return try {
            touchExecutor.execute {
                if (!session.invokeSiri()) {
                    debugLog("Siri request dropped: event channel is unavailable")
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun onIap2Incoming(frame: Iap2Frame) {
        if (closed) return
        hudBridge?.onFrame(frame)
        Iap2PhoneDiagnostics.decode(frame)?.let { diagnostic ->
            runCatching { onPhoneDiagnostic(diagnostic) }
                .onFailure { debugLog("Phone state diagnostic failed", it) }
            debugLog("iAP2 phone ${diagnostic.safeSummary()}")
        }
        if (frame.messageId != NOW_PLAYING_UPDATE) return
        try {
            val state = nowPlaying.update(frame)
            val snapshot = synchronized(nowPlayingLock) {
                CarPlayNowPlayingSnapshot(
                    state = state,
                    artwork = nowPlayingSnapshot.artwork?.takeIf {
                        it.fileTransferId == state.artworkFileTransferId
                    },
                ).also { nowPlayingSnapshot = it }
            }
            publishNowPlaying(snapshot)
        } catch (error: RuntimeException) {
            debugLog("Could not decode iAP2 NowPlayingUpdate", error)
        }
    }

    private fun startFileTransferReceiver(session: Iap2Session) {
        val receiver = synchronized(fileTransferReceivers) {
            if (closed || fileTransferReceivers.containsKey(session)) return
            Iap2FileTransferReceiver(
                session = session,
                isArtworkCached = { fileTransferId ->
                    synchronized(nowPlayingLock) {
                        nowPlayingSnapshot.state?.artworkFileTransferId == fileTransferId &&
                            nowPlayingSnapshot.artwork?.fileTransferId == fileTransferId
                    }
                },
                onArtwork = ::onArtwork,
                onLog = ::debugLog,
            ).also { fileTransferReceivers[session] = it }
        }
        receiver.start()
    }

    private fun stopFileTransferReceiver(session: Iap2Session) {
        val receiver = synchronized(fileTransferReceivers) {
            fileTransferReceivers.remove(session)
        }
        receiver?.close()
    }

    private fun stopFileTransferReceivers() {
        val receivers = synchronized(fileTransferReceivers) {
            fileTransferReceivers.values.toList().also { fileTransferReceivers.clear() }
        }
        receivers.forEach(Iap2FileTransferReceiver::close)
    }

    private fun onArtwork(artwork: Iap2TransferredArtwork) {
        if (closed) return
        val snapshot = synchronized(nowPlayingLock) {
            val state = nowPlayingSnapshot.state
            if (state?.artworkFileTransferId != artwork.fileTransferId) return
            CarPlayNowPlayingSnapshot(
                state = state,
                artwork = CarPlayArtwork(artwork.fileTransferId, artwork.bytes),
            ).also { nowPlayingSnapshot = it }
        }
        publishNowPlaying(snapshot)
    }

    private fun publishNowPlaying(snapshot: CarPlayNowPlayingSnapshot) {
        try {
            uiListener?.onNowPlaying(snapshot)
        } catch (error: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "now playing callback failed", error)
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        closeReceivers()
        stopFileTransferReceivers()
        publishNowPlaying(CarPlayNowPlayingSnapshot())
        mainHandler.removeCallbacksAndMessages(null)
        availabilityPollGeneration.incrementAndGet()
        permissionPollGeneration += 1
        touchExecutor.shutdownNow()
        closeBestEffort("HUD bridge") { hudBridge?.close() }
        val service = vpnService
        unbindVpn()
        Thread(
            {
                try {
                    wirelessRun?.let(::closeWirelessRun)
                    closeBestEffort("CSM") { csm?.close() }
                    csm = null
                    closeBestEffort("USBMUX") { mux?.close() }
                    mux = null
                    closeBestEffort("VPN/NCM") { service?.detach() }
                    closeBestEffort("MFi") { mfiSession?.close() }
                    mfiSession = null
                    closeBestEffort("location provider") { locationProvider?.close() }
                    closeBestEffort("E01 vehicle status provider") {
                        vehicleStatusProvider?.close()
                    }
                    vehicleStatusProvider = null
                } finally {
                    executor.shutdownNow()
                    tunnelExecutor.shutdownNow()
                    try {
                        // A timed wait is only a progress check, never permission to overlap runs.
                        for (worker in listOf(executor, tunnelExecutor, touchExecutor)) {
                            while (!worker.awaitTermination(EXECUTOR_CLOSE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) {
                                debugLog("Controller cleanup still waiting for worker termination")
                            }
                        }
                        // Work already in flight may have assigned resources after the first sweep.
                        wirelessRun?.let(::closeWirelessRun)
                        closeBestEffort("late CSM") { csm?.close() }
                        closeBestEffort("late USBMUX") { mux?.close() }
                        closeBestEffort("late MFi") { mfiSession?.close() }
                        closeBestEffort("late VPN") { vpnService?.detach() }
                        unbindVpn()
                        if (!cleanupFailed.get()) teardownComplete.countDown()
                        else debugLog("Controller cleanup could not be confirmed; next connection blocked")
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            },
            "xcertplay-controller-teardown",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Waits for USB, iAP2, MFi and VPN teardown; intended for a non-main lifecycle thread. */
    fun awaitClosed(timeoutMillis: Long): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        return try {
            teardownComplete.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun startMfi() {
        availabilityPollGeneration.incrementAndGet()
        phase = Phase.MFI
        onStatus(CarPlayStatus.DiscoveringMfi)
        val offlineDirectory = java.io.File(appContext.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)
        openLocalMfi(offlineDirectory)
    }

    private fun startWireless() {
        val identification = config.identification
        if (identification.wireless == null) {
            fail(IllegalStateException("Wireless CarPlay requires Iap2IdentificationConfig.wireless"))
            return
        }
        val bluetoothAddress = config.wirelessBluetoothDeviceAddress
            ?: return fail(IllegalStateException("Wireless CarPlay requires wirelessBluetoothDeviceAddress"))
        val headUnitHotspot =
            config.wirelessHotspotMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT
        val ssid = config.manualHotspotSsid
        if (!config.wirelessSppValidationOnly && headUnitHotspot && ssid.isNullOrBlank()) {
            fail(IllegalStateException("Head-unit hotspot requires manualHotspotSsid"))
            return
        }
        val passphrase = config.manualHotspotPassphrase.orEmpty()
        val offlineDirectory = java.io.File(appContext.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)
        val bluetoothBackend = WirelessBluetoothBackendResolver.resolve(appContext)
        if (bluetoothBackend.type == WirelessBluetoothBackendType.UNAVAILABLE) {
            fail(
                WirelessBluetoothException(
                    backend = bluetoothBackend.type,
                    kind = WirelessBluetoothFailureKind.BACKEND_UNAVAILABLE,
                    message = "Wireless CarPlay requires a supported Bluetooth backend",
                ),
            )
            return
        }
        val run = synchronized(lifecycleLock) {
            if (closed || wirelessRun != null) {
                bluetoothBackend.close()
                return
            }
            WirelessRun(
                bluetoothBackend = bluetoothBackend,
                bluetoothProfileRelease =
                    if (isGkui && bluetoothBackend.type == WirelessBluetoothBackendType.GOC) {
                        com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseExecutor(
                            com.shilapi.xcertplay.network.ReflectiveEcarxBluetoothProfileControl
                                .fromContext(appContext),
                        )
                    } else {
                        null
                    },
            ).also { wirelessRun = it }
        }
        phase = Phase.MFI
        onStatus(CarPlayStatus.DiscoveringMfi)
        executor.execute {
            var wirelessStage = "mfi-load"
            var preserveWifi = false
            try {
                val client = LocalMfiAuthenticationClient.load(offlineDirectory) { size ->
                    debugLog("mfi local signature digestBytes=$size")
                }
                if (closed) return@execute
                mfiSession = MfiSession(client, null)
                onStatus(CarPlayStatus.MfiReady)

                wirelessStage = "spp-connect"
                onStatus(CarPlayStatus.WaitingForWirelessSpp)
                debugLog(
                    "wireless Bluetooth backend=${bluetoothBackend.type.label} " +
                        "remote=$bluetoothAddress",
                )
                val connection = bluetoothBackend.connect(
                    bluetoothAddress = bluetoothAddress,
                    fallbackAccessoryBluetoothMac = airPlayConfig.btMac,
                )
                val session = try {
                    Iap2Session.openWireless(
                        connection.stream,
                        traceContext = "wireless-${bluetoothBackend.type.name.lowercase(Locale.US)}",
                        onTrace = ::debugLog,
                    )
                } catch (error: Throwable) {
                    runCatching { connection.stream.close() }
                    throw error
                }
                run.bootstrap = session
                csm = session
                if (!isCurrentWirelessRun(run)) return@execute

                wirelessStage = "iap2-ready"
                if (!session.awaitReady(WIRELESS_IAP2_READY_TIMEOUT_MILLIS)) {
                    throw WirelessBluetoothException(
                        backend = bluetoothBackend.type,
                        kind = WirelessBluetoothFailureKind.IAP2_READY,
                        message = "Timed out waiting for wireless iAP2 link readiness",
                    )
                }
                debugLog("wireless iAP2 link ready backend=${bluetoothBackend.type.label}")

                wirelessStage = "hotspot-start"
                onStatus(CarPlayStatus.AttachingNetwork)
                if (config.wirelessSppValidationOnly) {
                    debugLog("wireless SPP/UUID and iAP2 validation complete; skipping network bring-up")
                    return@execute
                }
                val hotspotManager: com.shilapi.xcertplay.network.WirelessHotspotManager =
                    when (config.wirelessHotspotMode) {
                        WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> {
                            if (headUnitCapabilities.legacySoftAp) {
                                com.shilapi.xcertplay.network.GkuiLegacySoftApManager(
                                    context = appContext,
                                    fallbackSsid = ssid,
                                    fallbackPassphrase = config.manualHotspotPassphrase,
                                    fallbackBand = config.manualHotspotBand,
                                    fallbackChannel = config.manualHotspotChannel,
                                    fallbackSecurity = config.manualHotspotSecurity,
                                    onDiagnostic = ::debugLog,
                                )
                            } else {
                                com.shilapi.xcertplay.network.ManualHotspotManager(
                                    context = appContext,
                                    ssid = ssid!!,
                                    passphrase = passphrase,
                                    band = config.manualHotspotBand,
                                    channel = config.manualHotspotChannel,
                                    security = config.manualHotspotSecurity,
                                    onDiagnostic = ::debugLog,
                                )
                            }
                        }
                        WirelessHotspotMode.WIFI_P2P ->
                            com.shilapi.xcertplay.network.WifiP2pGroupBackend(appContext)
                    }
                run.hotspot = hotspotManager
                applyWirelessBandOverrides(run, config.wirelessHotspotMode)
                val hotspot = hotspotManager.start(WIRELESS_HOTSPOT_START_TIMEOUT_MILLIS)
                if (!isCurrentWirelessRun(run)) return@execute
                val hostAddress = hotspot.hostAddress
                    ?: throw IllegalStateException("Wireless hotspot did not report a host address")
                val hostAddressText = hostAddress.hostAddress
                    ?: throw IllegalStateException("Wireless hotspot host address has no textual form")
                val hostAddresses = listOf(hostAddressText)
                val liveIdentification = identification.copy(
                    wireless = Iap2WirelessIdentification(
                        bluetoothMac = connection.accessoryBluetoothMac,
                        ssid = hotspot.ssid,
                    ),
                )
                val endpoint = com.shilapi.xcertplay.transport.Iap2WirelessCarPlayEndpoint(
                    ssid = hotspot.ssid,
                    passphrase = hotspot.passphrase,
                    channel = hotspot.channel,
                    security = hotspot.security,
                    ipAddresses = hostAddresses,
                    airPlayPort = airPlayConfig.port,
                    deviceIdentifier = airPlayConfig.deviceId,
                    publicKey = identity.publicKeyHex,
                    sourceVersion = airPlayConfig.sourceVersion,
                )

                val service = awaitVpnService()
                    ?: throw IllegalStateException("Wireless CarPlay could not bind to CarPlayVpnService")
                run.service = service
                wirelessStage = "airplay-attach"
                synchronized(lifecycleLock) {
                    if (!isCurrentWirelessRun(run)) return@execute
                    media.setIapTunnelHandler { owner, stream ->
                        startWirelessTunnelControl(run, owner, stream, liveIdentification, endpoint, client)
                    }
                    when (val attach = service.attachWireless(
                        bindAddress = hostAddress,
                        config = airPlayConfig,
                        identity = identity,
                        pairings = pairings,
                        mfi = client,
                        listener = wirelessSessionListener(run),
                        media = media,
                    )) {
                        CarPlayVpnService.AttachResult.Started ->
                            debugLog("wireless AirPlay listener attached bind=$hostAddressText port=${airPlayConfig.port}")
                        CarPlayVpnService.AttachResult.AlreadyStarted ->
                            debugLog("wireless AirPlay listener already attached bind=$hostAddressText")
                        is CarPlayVpnService.AttachResult.Failed ->
                            throw IllegalStateException(
                                "Wireless AirPlay listener attach failed: ${attach.message}",
                            )
                    }
                }

                wirelessStage = "bonjour-start"
                val bonjour = CarPlayBonjour(
                    context = appContext,
                    config = airPlayConfig,
                    identity = identity,
                    advertisedHost = hostAddressText,
                    useInterfaceMdns = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M,
                    onEvent = { event -> debugLog("wireless bonjour ${event.diagnosticSummary()}") },
                )
                run.bonjour = bonjour
                bonjour.start()
                if (!isCurrentWirelessRun(run)) return@execute
                debugLog("wireless Bonjour advertising _airplay._tcp on $hostAddressText:${airPlayConfig.port}")

                wirelessStage = "iap2-control"
                onStatus(CarPlayStatus.ConnectingControl)
                val mfi = Iap2MfiAuthenticationClient(client)
                val result = Iap2WirelessControlClient(session, mfi).run(
                    identification = liveIdentification,
                    endpoint = endpoint,
                    locationProvider = if (config.locationReportingEnabled) locationProvider else null,
                    locationRequest = run.locationRequest,
                    vehicleStatusProvider = vehicleStatusProvider,
                    onReady = { startFileTransferReceiver(session) },
                    onStopped = { stopFileTransferReceiver(session) },
                    onIncoming = ::onIap2Incoming,
                    onProgress = { message ->
                        debugLog(message)
                        if (message == "iap2 authentication accepted") {
                            onStatus(CarPlayStatus.RunningWirelessControl)
                        }
                    },
                )
                debugLog(
                    "wireless control terminal=${result.terminal} stage=${result.stage} " +
                        "carPlayStartSessionsSent=${result.carPlayStartSessionsSent} " +
                        "wirelessCarPlayAvailable=${result.wirelessCarPlayAvailableSeen}",
                )
                if (result.wirelessCarPlayAvailableSeen && isCurrentWirelessRun(run)) {
                    try {
                        hotspotManager.onCarPlayConfirmed()
                    } catch (error: Throwable) {
                        debugLog("wireless hotspot onCarPlayConfirmed failed", error)
                    }
                }
                preserveWifi = preserveWifiAfterBootstrap(run)
                if (!preserveWifi && isCurrentWirelessRun(run)) {
                    fail(IllegalStateException("Wireless control closed at stage=${result.stage}"))
                }
            } catch (error: Throwable) {
                preserveWifi = error !is Error && wirelessStage == "iap2-control" &&
                    preserveWifiAfterBootstrap(run)
                if (!preserveWifi && isCurrentWirelessRun(run)) {
                    debugLog("wireless bring-up failed at stage=$wirelessStage", error)
                    val message = error.message ?: error.javaClass.simpleName
                    val classified = if (wirelessStage == "hotspot-start" && error is SecurityException) {
                        com.shilapi.xcertplay.network.WirelessNetworkException(
                            com.shilapi.xcertplay.network.WirelessNetworkBlocker.PERMISSION,
                            "Network setup permission denied", error,
                        )
                    } else error
                    fail(IllegalStateException("wireless $wirelessStage: $message", classified))
                }
                if (error is Error) throw error
            } finally {
                val bootstrap = run.bootstrap
                if (csm === bootstrap) csm = null
                closeBestEffort("wireless bootstrap") { bootstrap?.close() }
                run.bootstrapLoopFinished = true
                if (!preserveWifi || run.stopped.get() || closed) closeWirelessRun(run)
            }
        }
    }

    private fun isCurrentWirelessRun(run: WirelessRun): Boolean =
        !closed && wirelessRun === run && !run.stopped.get()

    private fun wirelessSessionListener(run: WirelessRun) =
        object : AirPlaySessionListener by sessionListener {
            override fun onSessionActive(session: AirPlaySession) {
                if (!isCurrentWirelessRun(run) || !run.proof.sessionActive(session)) return
                sessionListener.onSessionActive(session)
                onStatus(CarPlayStatus.RunningWirelessControl)
                runCatching { run.hotspot?.onCarPlayConfirmed() }
                    .onFailure { debugLog("wireless hotspot confirmation failed", it) }
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                if (!isCurrentWirelessRun(run) || !run.proof.frameRendered(session)) return
                uiListener?.onVideoFrameRendered(session)
            }

            override fun onSessionEnded(session: AirPlaySession) {
                if (!isCurrentWirelessRun(run) || !run.proof.sessionEnded(session)) return
                sessionListener.onSessionEnded(session)
                stopWirelessRun(run, "Wireless AirPlay session ended")
            }

            override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
                if (!isCurrentWirelessRun(run)) return
                if (type.equals("disableBluetooth", true) || type.equals("disable-bluetooth", true)) {
                    if (run.proof.handoffRequested(session)) maybeReleaseWirelessBootstrap(run)
                }
                sessionListener.onCommand(session, type, params)
            }

            override fun onTransportError(message: String) {
                if (!isCurrentWirelessRun(run)) return
                sessionListener.onTransportError(message)
                stopWirelessRun(run, message)
            }
        }

    private fun preserveWifiAfterBootstrap(run: WirelessRun): Boolean {
        if (!isCurrentWirelessRun(run) || !run.proof.mayKeepWifi()) return false
        debugLog("wireless Bluetooth bootstrap ended; retaining Wi-Fi session")
        // A request alone is only provisional evidence; an active AirPlay session needs no tunnel.
        mainHandler.postDelayed({
            if (isCurrentWirelessRun(run) && !run.proof.hasLiveWifi()) {
                stopWirelessRun(run, "Wireless handoff did not establish an AirPlay session")
            }
        }, 20_000L)
        return true
    }

    private fun maybeReleaseWirelessBootstrap(run: WirelessRun) {
        if (!isCurrentWirelessRun(run) || !run.proof.mayReleaseBluetooth() ||
            !run.bootstrapReleased.compareAndSet(false, true)) return
        Thread({
            if (!isCurrentWirelessRun(run)) return@Thread
            debugLog("wireless tunnel ready; releasing GOC Bluetooth bootstrap")
            releaseGkuiBluetoothProfiles(run)
            if (!isCurrentWirelessRun(run)) return@Thread
            closeBestEffort("wireless bootstrap") { run.bootstrap?.close() }
        }, "geekplay-wireless-handoff").apply { isDaemon = true; start() }
    }

    private fun releaseGkuiBluetoothProfiles(run: WirelessRun) {
        val release = run.bluetoothProfileRelease ?: return
        val action = com.shilapi.xcertplay.network.GkuiBluetoothProfileReleasePolicy.resolve(
            mediaUsesCarPlay =
                airPlayConfig.mediaAudioTransport == com.shilapi.xcertplay.airplay.AudioTransportMode.CARPLAY,
            phoneUsesCarPlay =
                airPlayConfig.phoneAudioTransport == com.shilapi.xcertplay.airplay.AudioTransportMode.CARPLAY,
        )
        when (action) {
            com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseAction.NONE -> {
                debugLog("wireless disableBluetooth profile release=not_required")
                return
            }
            com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseAction.UNSUPPORTED_HFP_ONLY -> {
                // GE13 exposes no working public HFP-only disconnect API; do not send GOC AT `SE`.
                debugLog("wireless disableBluetooth profile release=unsupported_hfp_only")
                return
            }
            com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseAction.A2DP_ONLY,
            com.shilapi.xcertplay.network.GkuiBluetoothProfileReleaseAction.HFP_AND_A2DP -> Unit
        }
        val selectedAddress = config.wirelessBluetoothDeviceAddress
            ?: return debugLog("wireless disableBluetooth profile release skipped: no selected address")
        val profiles = try {
            run.bluetoothBackend.audioProfiles(PROFILE_RELEASE_PROFILE_TIMEOUT_MILLIS)
        } catch (error: Exception) {
            debugLog("wireless disableBluetooth profile lookup failed", error)
            return
        }
        if (!isCurrentWirelessRun(run)) return
        val result = release.execute(action, selectedAddress, profiles)
        debugLog("wireless disableBluetooth profile release=${result.diagnosticSummary()}")
    }

    private fun startWirelessTunnelControl(
        run: WirelessRun,
        owner: AirPlaySession,
        stream: BlockingDuplexByteStream,
        identification: Iap2IdentificationConfig,
        endpoint: Iap2WirelessCarPlayEndpoint,
        client: LocalMfiAuthenticationClient,
    ): Boolean {
        val channel = synchronized(run) {
            if (!isCurrentWirelessRun(run) || run.tunnel != null ||
                !run.proof.tunnelStarted(owner)) return false
            Iap2Session.openTunnel(stream).also { run.tunnel = it }
        }
        return try {
            tunnelExecutor.execute {
                try {
                    Iap2WirelessControlClient(channel, Iap2MfiAuthenticationClient(client)).run(
                        identification = identification,
                        endpoint = endpoint,
                        locationProvider = if (config.locationReportingEnabled) locationProvider else null,
                        locationRequest = run.locationRequest,
                        continueLocationRequest = true,
                        vehicleStatusProvider = vehicleStatusProvider,
                        onReady = {
                            if (isCurrentWirelessRun(run) && run.proof.tunnelReady(owner)) {
                                startFileTransferReceiver(channel)
                                debugLog("wireless Type-130 iAP2 ready")
                                maybeReleaseWirelessBootstrap(run)
                            }
                        },
                        onStopped = { stopFileTransferReceiver(channel) },
                        onIncoming = {
                            if (isCurrentWirelessRun(run)) onIap2Incoming(it)
                        },
                        onProgress = { if (isCurrentWirelessRun(run)) debugLog("iAP tunnel $it") },
                    )
                    stopWirelessRun(run, "Wireless iAP2 tunnel ended")
                } catch (error: Exception) {
                    stopWirelessRun(run, "Wireless iAP2 tunnel: ${error.message}")
                } finally {
                    closeBestEffort("wireless tunnel") { channel.close() }
                    synchronized(run) { if (run.tunnel === channel) run.tunnel = null }
                }
            }
            true
        } catch (error: Exception) {
            closeBestEffort("wireless tunnel") { channel.close() }
            synchronized(run) { if (run.tunnel === channel) run.tunnel = null }
            false
        }
    }

    private fun stopWirelessRun(run: WirelessRun, message: String) {
        if (!isCurrentWirelessRun(run)) return
        fail(IllegalStateException(message))
        Thread({ closeWirelessRun(run) }, "geekplay-wireless-stop")
            .apply { isDaemon = true; start() }
    }

    private fun applyWirelessBandOverrides(
        run: WirelessRun,
        mode: WirelessHotspotMode,
    ) {
        if (!isGkui) return
        when (mode) {
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT -> {
                if (!config.softApPreferFiveGhz) return
                val override = com.shilapi.xcertplay.network.E01SoftApBandOverride(
                    context = appContext,
                    onDiagnostic = ::debugLog,
                )
                val apControl = com.shilapi.xcertplay.network.WifiApConfigurationLookup(appContext)
                run.softApBandOverride = override
                val result = override.applyFiveGhz(apControl)
                debugLog("softap-5g override result=$result")
            }
            WirelessHotspotMode.WIFI_P2P -> {
                if (!config.p2pPreferFiveGhz) return
                val override = com.shilapi.xcertplay.network.E01P2pBandOverride(
                    context = appContext,
                    onDiagnostic = ::debugLog,
                )
                run.p2pBandOverride = override
                override.applyFiveGhz()
            }
        }
    }

    private fun closeWirelessRun(run: WirelessRun) {
        run.stopped.set(true)
        closeBestEffort("wireless bootstrap") { run.bootstrap?.close() }
        closeBestEffort("wireless tunnel") { run.tunnel?.close() }
        closeBestEffort("wireless Bluetooth backend") { run.bluetoothBackend.close() }
        closeBestEffort("wireless Bonjour") { run.bonjour?.close() }
        synchronized(lifecycleLock) {
            if (wirelessRun === run) {
                media.setIapTunnelHandler(null)
                closeBestEffort("wireless AirPlay listener") { run.service?.detach() }
                closeBestEffort("wireless hotspot") { run.hotspot?.close() }
                closeBestEffort("softap-5g override") { run.softApBandOverride?.close() }
                closeBestEffort("p2p-5g override") { run.p2pBandOverride?.close() }
                // Keep the attempt registered until its bootstrap finally block has cleaned up
                // resources created concurrently with a close during bring-up.
                if (run.bootstrapLoopFinished) wirelessRun = null
            }
        }
    }

    private fun openLocalMfi(directory: java.io.File) {
        debugLog("mfi discovery backend=LocalOffline remoteFallback=disabled")
        executor.execute {
            try {
                val signatures = AtomicInteger(0)
                val client = LocalMfiAuthenticationClient.load(directory) { size ->
                    debugLog("mfi local signature count=${signatures.incrementAndGet()} digestBytes=$size")
                }
                if (closed || phase != Phase.MFI) return@execute
                mfiSession = MfiSession(client, null)
                debugLog("mfi local offline ready protocolMajor=${client.protocolMajor()} certificateBytes=${client.readCertificate().size}")
                onStatus(CarPlayStatus.MfiReady)
                startIphone()
            } catch (error: Throwable) {
                // A broken local identity must fail closed rather than silently use the helper.
                fail(error)
            }
        }
    }

    private fun startIphone() {
        availabilityPollGeneration.incrementAndGet()
        hudBridge?.clear()
        phase = Phase.IPHONE
        reenumerationAttempts = 0
        onStatus(CarPlayStatus.DiscoveringIphone)
        checkIphoneAvailability()
    }

    private fun checkIphoneAvailability() {
        if (closed || phase != Phase.IPHONE) return
        val device = iphoneHost.discover().firstOrNull()
        if (device == null) {
            onStatus(CarPlayStatus.WaitingForIphone)
            scheduleAvailabilityPoll(Phase.IPHONE, ::checkIphoneAvailability)
        } else {
            debugLog(
                "wired iPhone discovered vid=0x${device.vendorId.toString(16)} " +
                    "pid=0x${device.productId.toString(16)}",
            )
            availabilityPollGeneration.incrementAndGet()
            requestIphonePermission(device)
        }
    }

    private fun requestIphonePermission(device: UsbDevice) {
        mainHandler.post { doRequestIphonePermission(device) }
    }

    private fun doRequestIphonePermission(device: UsbDevice) {
        if (closed) return
        try {
            when (val request = iphoneHost.requestPermission(device)) {
                is IphoneUsbHost.PermissionRequest.AlreadyGranted -> {
                    debugLog("wired iPhone USB permission already granted")
                    permissionGrant.set(false)
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(request.device))
                }
                is IphoneUsbHost.PermissionRequest.Requested -> {
                    debugLog("wired iPhone USB permission requested")
                    permissionGrant.set(false)
                    onStatus(CarPlayStatus.RequestingIphonePermission)
                    pollIphonePermission(device)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun onIphonePermission(result: IphoneUsbHost.PermissionResult) {
        when (result) {
            is IphoneUsbHost.PermissionResult.Granted -> {
                // The system broadcast and the polling fallback can both observe the grant.
                if (!permissionGrant.compareAndSet(false, true)) return
                debugLog("wired iPhone USB permission granted")
                permissionPollGeneration++
                when (phase) {
                    Phase.REENUMERATION, Phase.IPHONE -> {
                        if (IphoneCarPlayConfiguration.find(result.device) != null) {
                            openDataPaths(result.device)
                        } else if (reenumerationAttempts < MAXIMUM_REENUMERATION_ATTEMPTS) {
                            beginReenumeration(result.device)
                        } else {
                            fail(
                                IphoneUsbException.Protocol(
                                    "iPhone did not expose a complete CarPlay USB configuration",
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
            is IphoneUsbHost.PermissionResult.Denied -> {
                permissionGrant.set(true)
                onStatus(CarPlayStatus.Failed("iPhone USB permission was denied"))
            }
        }
    }

    /** Some Android builds grant the dialog without delivering the permission broadcast. */
    private fun pollIphonePermission(device: UsbDevice) {
        val generation = ++permissionPollGeneration
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        val check = object : Runnable {
            override fun run() {
                if (closed || generation != permissionPollGeneration) return
                if (usbManager.hasPermission(device)) {
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(device))
                    return
                }
                if (System.nanoTime() >= deadlineNanos) {
                    if (permissionGrant.compareAndSet(false, true)) {
                        onStatus(
                            CarPlayStatus.Failed(
                                "iPhone USB permission was not granted; tap Reconnect iPhone to retry",
                            ),
                        )
                    }
                    return
                }
                mainHandler.postDelayed(this, PERMISSION_POLL_INTERVAL_MILLIS)
            }
        }
        mainHandler.postDelayed(check, PERMISSION_POLL_INTERVAL_MILLIS)
    }

    private fun beginReenumeration(device: UsbDevice) {
        phase = Phase.REENUMERATION
        reenumerationAttempts += 1
        onStatus(CarPlayStatus.SelectingConfiguration)
        iphoneHost.requestCarPlayReenumerationAsync(device, executor) { transition ->
            when (transition) {
                IphoneUsbHost.TransitionResult.ReenumerationRequested ->
                    onStatus(CarPlayStatus.WaitingForReenumeration)
                is IphoneUsbHost.TransitionResult.Failed -> fail(transition.error)
            }
        }
    }

    private fun onIphoneAttached(device: UsbDevice) {
        when (phase) {
            Phase.REENUMERATION, Phase.IPHONE -> {
                availabilityPollGeneration.incrementAndGet()
                requestIphonePermission(device)
            }
            else -> Unit
        }
    }

    private fun scheduleAvailabilityPoll(phase: Phase, check: () -> Unit) {
        val generation = availabilityPollGeneration.get()
        mainHandler.postDelayed(
            {
                if (
                    !closed &&
                    this.phase == phase &&
                    generation == availabilityPollGeneration.get()
                ) {
                    check()
                }
            },
            DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS,
        )
    }

    private fun openDataPaths(device: UsbDevice) {
        phase = Phase.DATAPATHS
        debugLog("wired opening iPhone USB data paths")
        onStatus(CarPlayStatus.SelectingConfiguration)
        onStatus(CarPlayStatus.OpeningDataPaths)
        iphoneHost.openIap2UsbSessionAsync(device, executor) { result ->
            when (result) {
                is IphoneUsbHost.Iap2SessionResult.Connected -> {
                    try {
                        val ncm = openNcm(device)
                        runStack(result.session, ncm)
                    } catch (error: Throwable) {
                        result.session.close()
                        fail(error)
                    }
                }
                is IphoneUsbHost.Iap2SessionResult.Failed -> fail(result.error)
            }
        }
    }

    private fun openNcm(device: UsbDevice): NcmUsbBridge {
        val configuration = IphoneCarPlayConfiguration.find(device)
            ?: throw IphoneUsbException.Protocol(
                "iPhone exposes no CarPlay configuration for NCM",
            )
        val function = NcmFunctionDiscovery.find(configuration)
            ?: throw IphoneUsbException.Protocol("iPhone configuration does not expose an NCM function")
        debugLog(
            "ncm config=${configuration.id} control=${function.control.id}/${function.control.alternateSetting}" +
                " data=${function.data.id}/${function.data.alternateSetting}" +
                " status=${function.statusIn?.address?.let { "0x${it.toString(16)}" } ?: "none"}" +
                " in=0x${function.bulkIn.address.toString(16)} out=0x${function.bulkOut.address.toString(16)}",
        )
        val connection = usbManager.openDevice(device)
            ?: throw IphoneUsbException.DeviceUnavailable("Could not open the iPhone NCM connection")
        return NcmUsbBridge.open(connection, function)
    }

    private fun runStack(usbSession: Iap2UsbSession, ncm: NcmUsbBridge) {
        phase = Phase.CONTROL
        var ncmOwnedLocally = true
        try {
            if (closed) return
            val mux = Iap2UsbMuxHost.open(usbSession)
            this.mux = mux
            debugLog("wired USBMUX host opened")
            onStatus(CarPlayStatus.Pairing)
            val pairingClient = LockdownPairingClient(mux)
            val savedPairRecord = loadPairRecord()
            var pairRecord = savedPairRecord ?: pairNewRecord(pairingClient)
            debugLog(
                if (savedPairRecord != null) {
                    "wired using saved Lockdown pair record"
                } else {
                    "wired created a new Lockdown pair record"
                },
            )
            onStatus(CarPlayStatus.ConnectingControl)
            val carKitClient = LockdownCarKitClient(mux)
            // Temporary lab capture, limited to accessory/authentication messages and two minutes.
            try {
                val relay = carKitClient.openService(pairRecord, config.label, "com.apple.syslog_relay")
                Thread({
                    try {
                        relay.use {
                            val deadline = System.nanoTime() + 120_000_000_000L
                            val pending = StringBuilder()
                            val relevant = Regex(" (accessoryd|ACCCarPlayService|iap2d|CarPlay)([\\[(])", RegexOption.IGNORE_CASE)
                            while (!closed && System.nanoTime() < deadline) {
                                val bytes = relay.recv(8192, 1000) ?: continue
                                if (bytes.isEmpty()) break
                                pending.append(bytes.toString(Charsets.UTF_8).replace('\u0000', '\n'))
                                while (true) {
                                    val end = pending.indexOf("\n")
                                    if (end < 0) break
                                    val line = pending.substring(0, end)
                                    pending.delete(0, end + 1)
                                    if (relevant.containsMatchIn(line)) debugLog("PHONE ${line.take(2000)}")
                                }
                                if (pending.length > 65536) pending.clear()
                            }
                        }
                        debugLog("phone authentication diagnostic capture ended")
                    } catch (error: Exception) {
                        debugLog("phone authentication diagnostic capture ended: ${error.javaClass.simpleName}")
                    }
                }, "carplay-lab-phone-diagnostics").apply { isDaemon = true; start() }
                debugLog("phone authentication diagnostic capture started")
            } catch (error: Exception) {
                debugLog("phone authentication diagnostics unavailable: ${error.message}")
            }
            val carkit = try {
                carKitClient.open(pairRecord, config.label)
            } catch (error: Throwable) {
                if (!isInvalidPairRecord(error)) throw error
                debugLog("saved Lockdown pair record rejected; pairing again")
                clearPairRecord()
                pairRecord = pairNewRecord(pairingClient)
                carKitClient.open(pairRecord, config.label)
            }
            debugLog("wired com.apple.carkit.service stream opened")
            // Lab transport diagnostics: packet headers only, never certificate or challenge data.
            fun wireSummary(bytes: ByteArray): String {
                if (bytes.size < 9 || bytes[0].toInt() and 0xff != 0xff ||
                    bytes[1].toInt() and 0xff != 0x5a) return "bytes=${bytes.size}"
                fun value(index: Int) = bytes[index].toInt() and 0xff
                return "bytes=${bytes.size} length=${(value(2) shl 8) or value(3)} " +
                    "flags=${value(4)} seq=${value(5)} ack=${value(6)} session=${value(7)}"
            }
            val tracedCarkit = object : com.shilapi.xcertplay.transport.BlockingDuplexByteStream {
                override fun send(data: ByteArray) {
                    debugLog("wired link TX begin ${wireSummary(data)}")
                    // Bound each TLS write while diagnosing the stalled certificate transfer.
                    for (offset in data.indices step 256) {
                        carkit.send(data.copyOfRange(offset, minOf(offset + 256, data.size)))
                    }
                    debugLog("wired link TX completed bytes=${data.size}")
                }
                override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
                    carkit.recv(maxBytes, timeoutMillis)?.also {
                        debugLog("wired link RX ${wireSummary(it)}")
                    }
                override fun close() = carkit.close()
            }
            val csm = Iap2Session.open(
                tracedCarkit,
                traceContext = "wired",
                onTrace = ::debugLog,
            )
            this.csm = csm
            debugLog(
                "wired iAP2 CSM channel opened usbMuxInterface=" +
                    usbSession.usbMuxInterfaceNumber,
            )

            val ncmHostMac = ncm.hostMac ?: config.hostMac
            debugLog("ncm using hostMac=${ncmHostMac.macString()}")
            if (!attachVpn(ncm, ncmHostMac)) {
                throw IphoneUsbException.DeviceUnavailable("Could not attach the NCM/VPN AirPlay transport")
            }
            ncmOwnedLocally = false
            debugLog("wired NCM/VPN AirPlay transport attached")
            if (closed) {
                vpnService?.detach()
                return
            }

            val mfi = mfiSession?.client
                ?: throw IphoneUsbException.DeviceUnavailable("Local MFi authenticator is unavailable")
            val endpoint = Iap2WiredCarPlayEndpoint(
                ipv6Addresses = listOf(config.linkLocal),
                airPlayPort = airPlayConfig.port,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                deviceIdentifier = ncmHostMac.macString(),
            )
            onStatus(CarPlayStatus.RunningControl)
            debugLog("wired iAP2 control starting")
            val result = Iap2WiredControlClient(csm, Iap2MfiAuthenticationClient(mfi)).run(
                identification = config.identification,
                endpoint = endpoint,
                availableCurrentMilliAmps = config.availableCurrentMilliAmps,
                usbHostInterfaceNumber = usbSession.usbMuxInterfaceNumber,
                timeoutMillis = Iap2WiredControlClient.NO_TIMEOUT_MILLIS,
                locationProvider = locationProvider,
                vehicleStatusProvider = vehicleStatusProvider,
                onReady = { startFileTransferReceiver(csm) },
                onStopped = { stopFileTransferReceiver(csm) },
                onIncoming = ::onIap2Incoming,
                onProgress = { message -> debugLog("wired $message") },
            )
            onStatus(
                when (result.terminal) {
                    Iap2WiredControlTerminal.TIMED_OUT -> CarPlayStatus.ControlEnded
                    Iap2WiredControlTerminal.CHANNEL_CLOSED ->
                        CarPlayStatus.Failed("CarPlay control channel closed")
                },
            )
        } catch (error: Throwable) {
            debugLog("wired bring-up failed", error)
            if (!ncmOwnedLocally) vpnService?.detach()
            fail(error)
        } finally {
            hudBridge?.clear()
            if (ncmOwnedLocally) ncm.close()
        }
    }

    private fun pairNewRecord(client: LockdownPairingClient): LockdownPairRecord =
        client.pair(
            label = config.label,
            hostId = hostId,
            systemBuid = systemBuid,
            totalTimeoutMillis = PAIR_TIMEOUT_MILLIS,
            isCancelled = { closed },
        ).pairRecord.also(savePairRecord)

    private fun isInvalidPairRecord(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause.message?.contains("InvalidPairRecord", ignoreCase = true) == true) return true
            cause = cause.cause
        }
        return false
    }

    private fun closeBestEffort(name: String, close: () -> Unit) {
        try {
            close()
        } catch (error: Throwable) {
            cleanupFailed.set(true)
            debugLog("$name teardown failed", error)
        }
    }

    private fun attachVpn(ncm: NcmUsbBridge, hostMac: ByteArray): Boolean {
        onStatus(CarPlayStatus.AttachingNetwork)
        val service = awaitVpnService() ?: run {
            debugLog("wired VPN service bind failed")
            ncm.close()
            return false
        }
        debugLog("wired VPN service bound; attaching NCM transport")
        val result = try {
            service.attach(
                ncm = ncm,
                linkLocal = config.linkLocal,
                hostMac = hostMac,
                config = airPlayConfig,
                identity = identity,
                pairings = pairings,
                mfi = mfiSession?.client,
                listener = sessionListener,
                media = media,
            )
        } catch (error: Throwable) {
            ncm.close()
            onStatus(CarPlayStatus.Failed(error.message ?: error.javaClass.simpleName))
            return false
        }
        return when (result) {
            CarPlayVpnService.AttachResult.Started -> {
                debugLog("wired VPN/NCM transport attach result=started")
                true
            }
            CarPlayVpnService.AttachResult.AlreadyStarted -> {
                debugLog("wired VPN/NCM transport attach result=already-started")
                ncm.close()
                false
            }
            is CarPlayVpnService.AttachResult.Failed -> {
                debugLog("wired VPN/NCM transport attach result=failed ${result.message}")
                ncm.close()
                onStatus(CarPlayStatus.Failed(result.message))
                false
            }
        }
    }

    private fun ByteArray.macString(): String =
        joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun awaitVpnService(): CarPlayVpnService? {
        vpnService?.let { return it }
        bindVpn()
        return try {
            if (vpnLatch.await(VPN_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) vpnService else null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun bindVpn() {
        if (vpnBound) return
        vpnBound = true
        try {
            val intent = Intent(appContext, CarPlayVpnService::class.java)
            if (!appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)) {
                vpnBound = false
                vpnLatch.countDown()
            }
        } catch (_: Throwable) {
            vpnBound = false
            vpnLatch.countDown()
        }
    }

    private fun unbindVpn() {
        if (!vpnBound) return
        vpnBound = false
        try {
            appContext.unbindService(serviceConnection)
        } catch (_: Exception) {
            // The service may have already been unbound.
        }
        vpnService = null
    }

    private fun closeReceivers() {
        listOfNotNull(permissionCloseable, attachCloseable).forEach {
            try {
                it.close()
            } catch (_: Exception) {
                // Receiver is already unregistered.
            }
        }
        permissionCloseable = null
        attachCloseable = null
    }

    private fun closeMfiSession() {
        val session = mfiSession
        mfiSession = null
        if (session != null) {
            executor.execute {
                try {
                    session.close()
                } catch (_: Exception) {
                    // Best effort.
                }
            }
        }
    }

    private fun fail(error: Throwable) {
        if (closed) return
        val wirelessFailure = error.findWirelessBluetoothFailure()
        onStatus(
            CarPlayStatus.Failed(
                message = error.message ?: error.javaClass.simpleName,
                wirelessBackend = wirelessFailure?.backend,
                wirelessFailure = wirelessFailure?.kind,
                networkBlocker = generateSequence(error) { it.cause }
                    .filterIsInstance<com.shilapi.xcertplay.network.WirelessNetworkException>()
                    .firstOrNull()?.blocker,
            ),
        )
    }

    private fun Throwable.findWirelessBluetoothFailure(): WirelessBluetoothException? {
        var current: Throwable? = this
        while (current != null) {
            if (current is WirelessBluetoothException) return current
            current = current.cause
        }
        return null
    }

    private fun debugLog(message: String) {
        Log.i(IphoneCarPlayConfiguration.TAG, message)
        try {
            uiListener?.onDebugLog(message)
        } catch (error: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", error)
        }
    }

    private fun debugLog(message: String, error: Throwable) {
        Log.w(IphoneCarPlayConfiguration.TAG, message, error)
        try {
            uiListener?.onDebugLog(
                "$message: ${error.message ?: error.javaClass.simpleName}",
            )
        } catch (callbackError: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", callbackError)
        }
    }

    private fun onStatus(status: CarPlayStatus) {
        if (closed) return
        mainHandler.post {
            if (!closed && status != lastReportedStatus) {
                lastReportedStatus = status
                uiListener?.onDebugLog(status.debugLogMessage())
                uiStatusReporter?.invoke(status)
            }
        }
    }

    private fun CarPlayStatus.debugLogMessage(): String = when (this) {
        CarPlayStatus.DiscoveringMfi ->
            "STEP mfi/start: loading the local software MFi identity"
        CarPlayStatus.MfiReady ->
            "STEP mfi/ready: MFi authentication provider is ready"
        CarPlayStatus.DiscoveringIphone ->
            "STEP usb/discover: searching for an iPhone USB device"
        CarPlayStatus.WaitingForIphone ->
            "STEP usb/wait: iPhone USB device not present; polling"
        CarPlayStatus.RequestingIphonePermission ->
            "STEP usb/permission: requesting USB access to the iPhone"
        CarPlayStatus.WaitingForReenumeration ->
            "STEP usb/reenum: waiting for the CarPlay USB configuration"
        CarPlayStatus.SelectingConfiguration ->
            "STEP usb/config: selecting the iPhone CarPlay configuration"
        CarPlayStatus.OpeningDataPaths ->
            "STEP usb/data: opening iAP2 and NCM USB data paths"
        CarPlayStatus.Pairing ->
            "STEP lockdown/pair: loading or creating the pairing record"
        CarPlayStatus.ConnectingControl ->
            "STEP lockdown/carkit: opening com.apple.carkit.service"
        CarPlayStatus.AttachingNetwork ->
            "STEP network/attach: attaching the AirPlay network transport"
        CarPlayStatus.RunningControl ->
            "STEP iap2/wired: wired iAP2 control loop running"
        CarPlayStatus.ControlEnded ->
            "STEP control/end: the control window ended"
        CarPlayStatus.WaitingForWirelessSpp ->
            "STEP wireless/bluetooth: opening the wireless iAP2 transport"
        CarPlayStatus.RunningWirelessControl ->
            "STEP iap2/wireless: wireless iAP2 control loop running"
        is CarPlayStatus.Failed ->
            "ERROR $message"
    }

    companion object {
        private const val NOW_PLAYING_UPDATE = 0x5001
        private const val PAIR_TIMEOUT_MILLIS = 5 * 60_000L
        private const val VPN_CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val PERMISSION_POLL_INTERVAL_MILLIS = 500L
        private const val PERMISSION_POLL_TIMEOUT_MILLIS = 120_000L
        private const val DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS = 2_000L
        private const val MAXIMUM_REENUMERATION_ATTEMPTS = 2
        private const val EXECUTOR_CLOSE_TIMEOUT_MILLIS = 2_000L
        private const val WIRELESS_HOTSPOT_START_TIMEOUT_MILLIS = 15_000L
        private const val WIRELESS_IAP2_READY_TIMEOUT_MILLIS = 10_000L
        private const val PROFILE_RELEASE_PROFILE_TIMEOUT_MILLIS = 3_000L
    }
}
