package com.geekplay.orchestration

import com.geekplay.platform.android.network.projectionEvidence

import com.geekplay.network.WirelessBluetoothServiceEndpoints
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
import android.os.Process
import android.util.Log
import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayContact
import com.geekplay.airplay.AirPlayDeviceInfo
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayIdentity
import com.geekplay.airplay.AirPlayKnobState
import com.geekplay.airplay.AirPlayMediaHandler
import com.geekplay.airplay.AirPlaySession
import com.geekplay.airplay.AirPlaySessionListener
import com.geekplay.airplay.PairingStore
import com.geekplay.iap2.message.Iap2HidMessages
import com.geekplay.iap2.message.Iap2MediaRemoteCommand
import com.geekplay.iap2.message.Iap2NowPlayingAccumulator
import com.geekplay.iap2.session.Iap2FileTransferReceiver
import com.geekplay.iap2.session.Iap2Session
import com.geekplay.iap2.wire.Iap2Frame
import com.geekplay.media.CarPlayMediaSessionBridge
import com.geekplay.mfi.Iap2MfiAuthenticationClient
import com.geekplay.mfi.LocalMfiAuthenticationClient
import com.geekplay.mfi.MfiAuthenticator
import com.geekplay.network.AndroidWirelessBluetoothAdapterFactory
import com.geekplay.network.CarPlayBonjour
import com.geekplay.network.CarPlayBonjourHandoff
import com.geekplay.network.CarPlayVpnService
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothDeviceLookup
import com.geekplay.network.WirelessBluetoothFailureKind
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.platform.android.network.AndroidHeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapter
import com.geekplay.platform.android.network.HeadUnitNetworkBackend
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkReadiness
import com.geekplay.platform.android.network.RetainedHeadUnitNetworkOwner
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import com.geekplay.platform.android.network.headUnitNetworkAddresses
import com.geekplay.platform.android.network.observeHeadUnitWifiState
import com.geekplay.transport.BlockingDuplexByteStream
import com.geekplay.transport.Iap2IdentificationConfig
import com.geekplay.transport.Iap2LocationProvider
import com.geekplay.transport.Iap2UsbMuxHost
import com.geekplay.transport.Iap2UsbSession
import com.geekplay.transport.Iap2WiredCarPlayEndpoint
import com.geekplay.transport.Iap2WiredControlClient
import com.geekplay.transport.Iap2WiredControlTerminal
import com.geekplay.transport.Iap2WirelessCarPlayEndpoint
import com.geekplay.transport.Iap2WirelessControlClient
import com.geekplay.transport.Iap2WirelessControlTerminal
import com.geekplay.transport.Iap2WirelessIdentification
import com.geekplay.transport.Iap2WirelessSecurity
import com.geekplay.transport.IphoneCarPlayConfiguration
import com.geekplay.transport.IphoneUsbException
import com.geekplay.transport.IphoneUsbHost
import com.geekplay.transport.IphoneUsbMatcher
import com.geekplay.transport.LockdownCarKitClient
import com.geekplay.transport.LockdownPairingClient
import com.geekplay.transport.LockdownPairRecord
import com.geekplay.transport.NcmFunctionDiscovery
import com.geekplay.transport.NcmUsbBridge
import com.geekplay.vehicle.status.VehicleStatusSource
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Inet6Address
import java.util.IdentityHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed class CarPlayStatus {
    data object DiscoveringMfi : CarPlayStatus()
    data object MfiReady : CarPlayStatus()
    data object WaitingForWifi : CarPlayStatus()
    data object WaitingForSystemLocation : CarPlayStatus()
    data object WaitingForManualHotspot : CarPlayStatus()
    data object WaitingForBluetooth : CarPlayStatus()
    data object StartingHotspot : CarPlayStatus()
    data class HotspotReady(
        val ssid: String,
        val band: String,
        val channel: Int,
        val bssid: String,
        val address: String,
        val backend: String,
    ) : CarPlayStatus()
    data object WaitingForPairedIphone : CarPlayStatus()
    data object ConnectingBluetooth : CarPlayStatus()
    data object RunningWireless : CarPlayStatus()
    data object WirelessActive : CarPlayStatus()
    data object DiscoveringIphone : CarPlayStatus()
    data object WaitingForIphone : CarPlayStatus()
    data object RequestingIphonePermission : CarPlayStatus()
    data object WaitingForReenumeration : CarPlayStatus()
    data object WiredDeviceDetached : CarPlayStatus()
    data object SelectingConfiguration : CarPlayStatus()
    data object OpeningDataPaths : CarPlayStatus()
    data object Pairing : CarPlayStatus()
    data object ConnectingControl : CarPlayStatus()
    data object AttachingNetwork : CarPlayStatus()
    data object RunningControl : CarPlayStatus()
    data object ControlEnded : CarPlayStatus()
    data class Failed(val failure: CarPlayFailure) : CarPlayStatus()
}

internal fun isWirelessHandoffInProgress(
    handoffRequested: Boolean,
    tunnelActive: Boolean,
    sessionActive: Boolean,
): Boolean = handoffRequested || tunnelActive || sessionActive

internal fun mayTryNextWirelessBluetoothDevice(error: Exception): Boolean =
    error !is WirelessBluetoothConnectException || error.mayTryNextDevice

internal fun resolveSelectedWirelessCarPlayDevice(
    address: String,
    lookup: WirelessBluetoothDeviceLookup,
    backend: WirelessBluetoothBackendType,
): WirelessBluetoothDevice? =
    when (lookup) {
        is WirelessBluetoothDeviceLookup.Found -> lookup.device
        WirelessBluetoothDeviceLookup.TransientlyUnavailable -> null
        WirelessBluetoothDeviceLookup.NotPaired ->
            throw CarPlayFailureException(
                CarPlayFailure(
                    stage = CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY,
                    kind = CarPlayFailureKind.DEVICE_DISCOVERY,
                    detail = "Selected wireless CarPlay device $address is not paired",
                    wirelessBackend = backend,
                ),
            )
    }

/**
 * Wires the complete wired or wireless CarPlay path: bundled MFi asset loading, iPhone bring-up,
 * iAP2 control, transport setup, and the AirPlay media/input sessions.
 *
 * All blocking document and USB work runs on one worker executor. Status callbacks are delivered on the
 * main thread. This class is the integration seam only and is not evidence of hardware operation.
 */
internal class CarPlayController(
    context: Context,
    private val config: CarPlayRuntimeConfig,
    private val airPlayConfig: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    private val media: AirPlayMediaHandler,
    private val loadPairRecord: () -> LockdownPairRecord? = { null },
    private val savePairRecord: (LockdownPairRecord) -> Unit = {},
    private val clearPairRecord: () -> Unit = {},
    private val locationProvider: Iap2LocationProvider? = null,
    private val vehicleStatusSource: VehicleStatusSource? = null,
    navigationGuidanceSink: NavigationGuidanceSink? = null,
    private val wirelessBluetoothAdapter: WirelessBluetoothAdapter =
        AndroidWirelessBluetoothAdapterFactory.create(context),
    private val headUnitNetworkAdapter: HeadUnitNetworkAdapter =
        AndroidHeadUnitNetworkAdapterFactory.create(context),
    private val networkOwner: RetainedHeadUnitNetworkOwner =
        RetainedHeadUnitNetworkOwner(headUnitNetworkAdapter),
    private val bonjourHandoff: CarPlayBonjourHandoff = CarPlayBonjourHandoff(),
    private val prefersWirelessIpv4: () -> Boolean = { false },
    private val rememberWirelessIpv4: () -> Unit = {},
) : Closeable {
    init {
        require(!config.locationReportingEnabled || locationProvider != null) {
            "A location provider is required when location reporting is enabled"
        }
        require(
            config.identification.vehicleProfile == null ||
                vehicleStatusSource != null,
        ) {
            "A vehicle-status source is required when vehicle status is declared"
        }
    }

    private enum class Phase { IDLE, MFI, WIRELESS, IPHONE, REENUMERATION, DATAPATHS, CONTROL }

    private data class UiCallbacks(
        val listener: AirPlaySessionListener,
        val reportStatus: (CarPlayStatus) -> Unit,
    )

    private data class WirelessBluetoothBootstrap(
        val channel: Iap2Session,
        val accessoryBluetoothMac: String,
    )

    private class AirPlayStartupTimeout : IOException("The iPhone did not open an AirPlay TCP connection")

    private val appContext = context.applicationContext
    private val iap2Trace: ((String) -> Unit)? =
        if (config.diagnosticLoggingEnabled) {
            { message -> debugLog(message) }
        } else {
            null
        }
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        ?: throw IllegalStateException("UsbManager is unavailable")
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
    private val touchDispatcher = CarPlayTouchDispatcher(
        send = { target, contacts ->
            (target as? AirPlaySession)?.sendTouch(contacts)
        },
        diagnosticLoggingEnabled = config.diagnosticLoggingEnabled,
    )
    private val controlInputExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { worker ->
            Thread(worker, "carplay-input").apply { isDaemon = true }
        }
    private val tunnelExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hostId = UUID.randomUUID().toString().uppercase(Locale.US)
    private val systemBuid = UUID.randomUUID().toString().uppercase(Locale.US)
    private val lifecycleLock = Any()
    private val uiCallbacks = AtomicReference<UiCallbacks?>(null)
    private val permissionGrant = AtomicBoolean(false)
    private val availabilityPollGeneration = AtomicInteger(0)
    private var permissionPollGeneration = 0
    private var pendingPermissionDeviceName: String? = null
    @Volatile private var wiredDataDeviceName: String? = null
    @Volatile private var wiredEndpoint: Iap2WiredCarPlayEndpoint? = null
    private var reenumerationAttempts = 0
    private var lastReportedStatus: CarPlayStatus? = null
    @Volatile private var closed = false
    @Volatile private var phase = Phase.IDLE
    @Volatile private var mfiAuthenticator: MfiAuthenticator? = null
    @Volatile private var mux: Iap2UsbMuxHost? = null
    @Volatile private var csm: Iap2Session? = null
    @Volatile private var activeSession: AirPlaySession? = null
    @Volatile private var viewAreaIndex = airPlayConfig.main.initialViewArea
    private val viewAreaGeneration = AtomicInteger(0)
    private val wirelessNetworkLock = Any()
    private var networkPreparation: CarPlayNetworkPreparation? = null
    @Volatile private var networkLease: HeadUnitNetworkLease? = null
    internal fun networkEvidence() = networkLease?.endpoint?.projectionEvidence()
    @Volatile private var networkServedSession = false
    @Volatile private var retainWirelessNetworkOnClose = false
    private val bonjour = AtomicReference<CarPlayBonjour?>(null)
    @Volatile private var bluetoothStream: BlockingDuplexByteStream? = null
    @Volatile private var bluetoothDevice: WirelessBluetoothDevice? = null
    @Volatile private var wirelessTunnelChannel: Iap2Session? = null
    @Volatile private var activeMediaRemoteSession: Iap2Session? = null
    private val fileTransferReceivers = IdentityHashMap<Iap2Session, Iap2FileTransferReceiver>()
    @Volatile private var wirelessIdentification: Iap2IdentificationConfig? = null
    @Volatile private var wirelessAirPlayEndpoint: Iap2WirelessCarPlayEndpoint? = null
    @Volatile private var vpnService: CarPlayVpnService? = null
    @Volatile private var vpnBound = false
    private val wirelessHandoffRequested = AtomicBoolean(false)
    private val wirelessTunnelReady = AtomicBoolean(false)
    private val wirelessActiveReported = AtomicBoolean(false)
    private val wirelessGeneration = AtomicInteger(0)
    private val nowPlaying = Iap2NowPlayingAccumulator()
    private val navigationGuidance =
        navigationGuidanceSink?.let(::Iap2NavigationGuidanceController)
    private val iap2Identification = config.identification.copy(routeGuidanceEnabled = navigationGuidance != null)

    private var permissionCloseable: Closeable? = null
    private var attachCloseable: Closeable? = null
    private var detachCloseable: Closeable? = null
    private var wifiStateObservation: Closeable? = null
    private var vpnLatch = CountDownLatch(1)
    private val teardownComplete = CountDownLatch(1)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            vpnService = (binder as CarPlayVpnService.LocalBinder).service
            vpnLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            vpnService = null
            fail(
                CarPlayFailure(
                    stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                    kind = CarPlayFailureKind.SERVICE_DISCONNECTED,
                    detail = "CarPlay VPN service disconnected",
                ),
            )
        }
    }

    private val sessionListener = object : AirPlaySessionListener {
        override fun onSessionActive(session: AirPlaySession) {
            networkServedSession = true
            activeSession = session
            val area = viewAreaIndex
            val generation = viewAreaGeneration.get()
            if (area != airPlayConfig.main.initialViewArea) {
                runCatching {
                    controlInputExecutor.execute {
                        if (
                            !closed &&
                            activeSession === session &&
                            viewAreaGeneration.get() == generation
                        ) {
                            session.showViewArea(area)
                        }
                    }
                }
            }
            debugLog(
                "AirPlay session active controller=${session.controllerId ?: "unknown"} " +
                    "peer=${session.host}",
            )
            uiCallbacks.get()?.listener?.onSessionActive(session)
        }

        override fun onSessionEnded(session: AirPlaySession) {
            if (activeSession === session) activeSession = null
            debugLog("AirPlay session ended peer=${session.host}")
            uiCallbacks.get()?.listener?.onSessionEnded(session)
        }

        override fun onTransportError(message: String) {
            debugLog("AirPlay transport error: $message")
            uiCallbacks.get()?.listener?.onTransportError(message)
        }

        override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
            debugLog(
                "AirPlay device info name=${info.name} deviceId=${info.deviceId} " +
                    "wifiMac=${info.wifiMac} model=${info.model}",
            )
            uiCallbacks.get()?.listener?.onDeviceInfo(session, info)
        }

        override fun onHostUiRequested(session: AirPlaySession) {
            uiCallbacks.get()?.listener?.onHostUiRequested(session)
        }

        override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
            debugLog(
                "AirPlay command type=$type params=${params.keys.sorted().joinToString(",")}",
            )
            if (
                config.transport == CarPlayTransport.WIRELESS &&
                !closed &&
                activeSession === session &&
                isBluetoothHandoffCommand(type) &&
                wirelessHandoffRequested.compareAndSet(false, true)
            ) {
                debugLog(
                    "wireless CarPlay Bluetooth handoff requested; " +
                        "waiting for tunnel iAP2 readiness",
                )
                armWirelessHandoffWatchdog(wirelessGeneration.get())
                maybeCompleteWirelessHandoff()
            }
            uiCallbacks.get()?.listener?.onCommand(session, type, params)
        }

        override fun onDebugLog(message: String) {
            forwardDebugLog(message)
        }
    }

    private fun ipv4RetryListener(generation: Int, bootstrap: Iap2Session): AirPlaySessionListener =
        object : AirPlaySessionListener by sessionListener {
            override fun onSessionActive(session: AirPlaySession) {
                if (isStaleWirelessRun(generation)) return
                if (!networkServedSession && session.controllerId != null) {
                    try {
                        rememberWirelessIpv4()
                        debugLog("wireless AirPlay IPv4 retry succeeded; saved network preference")
                    } catch (error: RuntimeException) {
                        debugLog("could not save wireless IPv4 preference", error)
                    }
                }
                sessionListener.onSessionActive(session)
            }

            override fun onSessionEnded(session: AirPlaySession) {
                if (isStaleWirelessRun(generation)) return
                if (networkServedSession) {
                    sessionListener.onSessionEnded(session)
                } else if (csm === bootstrap) {
                    // Finish this attempt without restarting the entire dual-stack runtime.
                    debugLog("wireless IPv4 AirPlay connection ended before the session became active")
                    closeBestEffort("IPv4 retry control channel") { bootstrap.close() }
                }
            }
        }

    fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ): Closeable {
        val callbacks = UiCallbacks(listener, reportStatus)
        uiCallbacks.set(callbacks)
        mainHandler.post {
            if (uiCallbacks.get() !== callbacks) return@post
            activeSession?.let(listener::onSessionActive)
            lastReportedStatus?.let(reportStatus)
        }
        return Closeable {
            uiCallbacks.compareAndSet(callbacks, null)
        }
    }

    fun isClosed(): Boolean = closed

    fun hasActiveAirPlayAttachment(): Boolean = synchronized(lifecycleLock) {
        !closed && vpnService?.isAttached() == true
    }

    fun start() {
        synchronized(this) {
            if (closed) return
        }
        vehicleStatusSource?.start()
        CarPlayMediaSessionBridge.attach(
            appContext,
            this,
            if (airPlayConfig.disableAudioOutput) null else ::sendMediaRemoteCommand,
        )
        if (config.transport == CarPlayTransport.WIRED) {
            permissionCloseable = iphoneHost.registerPermissionReceiver(::onIphonePermission)
            attachCloseable = iphoneHost.registerAttachReceiver(::onIphoneAttached)
            detachCloseable = iphoneHost.registerDetachReceiver(::onIphoneDetached)
        }
        startMfi()
    }

    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return touchDispatcher.submit(session, contacts)
    }

    fun sendKnob(state: AirPlayKnobState, momentary: Boolean): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        if (!session.isEventChannelReady()) return false
        return try {
            controlInputExecutor.execute {
                if (closed || activeSession !== session) return@execute
                if (!session.sendKnob(state, momentary)) {
                    debugLog("CarPlay knob input dropped: event channel is unavailable")
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun sendMedia(index: Int): Boolean {
        // The OEM Bluetooth AVRCP path owns media keys in display-only mode.
        if (closed || airPlayConfig.disableAudioOutput) return false
        val session = activeSession ?: return false
        if (!session.isEventChannelReady()) return false
        return try {
            controlInputExecutor.execute {
                if (closed || activeSession !== session) return@execute
                if (!session.sendMedia(index)) {
                    debugLog("CarPlay media input dropped: event channel is unavailable")
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun requestSiri(): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        if (!session.isEventChannelReady()) return false
        return try {
            controlInputExecutor.execute {
                if (closed || activeSession !== session) return@execute
                if (!session.invokeSiri()) {
                    debugLog("Siri request dropped: event channel is unavailable")
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun setNightMode(night: Boolean): Boolean {
        if (closed) return false
        return activeSession?.setNightMode(night) ?: false
    }

    fun showViewArea(index: Int): Boolean {
        if (closed) return false
        if (index !in 0 until (airPlayConfig.main.viewAreas?.size ?: 1)) return false
        viewAreaIndex = index
        val generation = viewAreaGeneration.incrementAndGet()
        val session = activeSession ?: return false
        return try {
            controlInputExecutor.execute {
                if (
                    !closed &&
                    activeSession === session &&
                    viewAreaGeneration.get() == generation
                ) {
                    session.showViewArea(index)
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun onIap2Incoming(frame: Iap2Frame) {
        navigationGuidance?.accept(frame)
        if (frame.messageId != NOW_PLAYING_UPDATE) return
        try {
            CarPlayMediaSessionBridge.publish(this, nowPlaying.update(frame))
        } catch (error: RuntimeException) {
            debugLog("Could not decode iAP2 NowPlayingUpdate", error)
        }
    }

    private fun activateMediaRemote(session: Iap2Session) {
        startFileTransferReceiver(session)
        activeMediaRemoteSession = session
        CarPlayMediaSessionBridge.setControlsAvailable(this, !airPlayConfig.disableAudioOutput)
    }

    private fun deactivateMediaRemote(session: Iap2Session) {
        stopFileTransferReceiver(session)
        if (activeMediaRemoteSession !== session) return
        activeMediaRemoteSession = null
        CarPlayMediaSessionBridge.setControlsAvailable(this, false)
    }

    private fun startFileTransferReceiver(session: Iap2Session) {
        val receiver = synchronized(fileTransferReceivers) {
            if (fileTransferReceivers.containsKey(session)) return
            Iap2FileTransferReceiver(
                session = session,
                isArtworkCached = { fileTransferId ->
                    CarPlayMediaSessionBridge.hasArtwork(this, fileTransferId)
                },
                onArtwork = { artwork ->
                    CarPlayMediaSessionBridge.publishArtwork(
                        this,
                        artwork.fileTransferId,
                        artwork.bytes,
                    )
                },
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
        receivers.forEach { it.close() }
    }

    private fun sendMediaRemoteCommand(command: Iap2MediaRemoteCommand): Boolean {
        if (closed || airPlayConfig.disableAudioOutput) return false
        val session = activeMediaRemoteSession ?: return false
        if (session.isClosed) return false
        return try {
            controlInputExecutor.execute {
                if (closed || activeMediaRemoteSession !== session || session.isClosed) return@execute
                try {
                    session.send(Iap2HidMessages.mediaReport(command), MEDIA_REMOTE_SEND_TIMEOUT_MILLIS)
                    // Consumer Control buttons are momentary: hold the press long enough for the
                    // phone to register the 0→1 edge before releasing, otherwise it may debounce
                    // the button as a glitch and never change track.
                    Thread.sleep(HID_REPORT_HOLD_MILLIS)
                    session.send(Iap2HidMessages.releaseMediaButtons(), MEDIA_REMOTE_SEND_TIMEOUT_MILLIS)
                } catch (error: Exception) {
                    debugLog("Could not send iAP2 media command $command", error)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun close() = close(retainNetworkForDisplayChange = false)

    internal fun closeForDisplayChange() = close(retainNetworkForDisplayChange = true)

    private fun close(retainNetworkForDisplayChange: Boolean) {
        synchronized(this) {
            if (closed) return
            retainWirelessNetworkOnClose = retainNetworkForDisplayChange
            closed = true
            stopWaitingForWifi()
        }
        uiCallbacks.set(null)
        closeReceivers()
        stopFileTransferReceivers()
        availabilityPollGeneration.incrementAndGet()
        wirelessGeneration.incrementAndGet()
        permissionPollGeneration += 1
        activeMediaRemoteSession = null
        CarPlayMediaSessionBridge.detach(appContext, this)
        navigationGuidance?.close()
        touchDispatcher.close()
        controlInputExecutor.shutdownNow()
        tunnelExecutor.shutdownNow()
        val service = vpnService
        unbindVpn()
        Thread(
            {
                try {
                    closeBestEffort("wireless Bluetooth adapter") {
                        wirelessBluetoothAdapter.close()
                    }
                    if (config.transport == CarPlayTransport.WIRELESS) {
                        closeBestEffort("wireless stack") { closeWirelessStack(service) }
                    } else {
                        closeBestEffort("CSM") { csm?.close() }
                        csm = null
                    }
                    closeBestEffort("USBMUX") { mux?.close() }
                    mux = null
                    wiredEndpoint = null
                    if (config.transport == CarPlayTransport.WIRED) {
                        closeBestEffort("VPN/NCM") { service?.detach() }
                    }
                    mfiAuthenticator = null
                    wirelessIdentification = null
                    wirelessAirPlayEndpoint = null
                    closeBestEffort("location provider") { locationProvider?.close() }
                    closeBestEffort("vehicle status source") {
                        vehicleStatusSource?.close()
                    }
                } finally {
                    executor.shutdownNow()
                    var interrupted = false
                    while (!executor.isTerminated) {
                        try {
                            executor.awaitTermination(
                                EXECUTOR_CLOSE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS,
                            )
                        } catch (_: InterruptedException) {
                            interrupted = true
                        }
                    }
                    if (interrupted) Thread.currentThread().interrupt()
                    teardownComplete.countDown()
                }
            },
            "geekplay-controller-teardown",
        ).apply {
            isDaemon = true
            start()
        }
    }

    internal fun reconfigureWiredDisplay(display: AirPlayDisplayConfig, updateVideoSize: () -> Unit): Boolean {
        if (closed || config.transport != CarPlayTransport.WIRED || wiredDataDeviceName == null) return false
        val control = csm?.takeUnless { it.isClosed } ?: return false
        val endpoint = wiredEndpoint ?: return false
        val service = vpnService ?: return false
        if (!service.reconfigureWiredDisplay(display) {
                activeSession = null
                viewAreaIndex = display.initialViewArea
                viewAreaGeneration.incrementAndGet()
                updateVideoSize()
            }
        ) return false
        control.send(Iap2WiredControlClient.carPlayStartSession(endpoint), MEDIA_REMOTE_SEND_TIMEOUT_MILLIS)
        debugLog("wired display restarted on the existing USB/NCM and iAP2 connection")
        return true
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
        debugLog("mfi discovery backend=Bundled assets")
        openBundledMfi()
    }

    private fun openBundledMfi() {
        executor.execute {
            try {
                if (config.transport == CarPlayTransport.WIRED) {
                    networkOwner.releaseRetained()
                }
                val client = appContext.assets.open(config.mfiCertificateAssetPath).use {
                    certificateInput ->
                    appContext.assets.open(config.mfiPrivateKeyAssetPath).use { privateKeyInput ->
                        LocalMfiAuthenticationClient.load(certificateInput, privateKeyInput)
                    }
                }
                val protocolMajor = client.protocolMajor()
                if (closed || phase != Phase.MFI) return@execute
                mfiAuthenticator = client
                debugLog("mfi bundled assets ready protocolMajor=$protocolMajor")
                onStatus(CarPlayStatus.MfiReady)
                startPhone()
            } catch (error: IOException) {
                if ((error as? HeadUnitNetworkException)?.reason == HeadUnitNetworkFailureReason.RELEASE_FAILED) {
                    fail(error, CarPlayFailureStage.WIRELESS_NETWORK, CarPlayFailureKind.NETWORK_RELEASE)
                    return@execute
                }
                fail(
                    CarPlayFailure(
                        stage = CarPlayFailureStage.MFI_AUTHENTICATION,
                        kind = CarPlayFailureKind.ASSET_LOAD,
                        detail = "Could not open bundled offline MFi assets",
                        causeType = error.javaClass.name,
                    ),
                )
            } catch (error: Throwable) {
                fail(error, CarPlayFailureStage.MFI_AUTHENTICATION)
            }
        }
    }

    private fun startPhone() {
        if (config.locationReportingEnabled) {
            val started = try {
                locationProvider?.start() == true
            } catch (error: Throwable) {
                Log.w(
                    IphoneCarPlayConfiguration.TAG,
                    "Could not prewarm the Android location provider",
                    error,
                )
                false
            }
            debugLog("location provider prewarmed=$started")
        }
        if (config.transport == CarPlayTransport.WIRELESS) {
            startWireless()
        } else {
            startIphone()
        }
    }

    @Synchronized
    private fun startWireless() {
        if (closed) return
        stopWaitingForWifi()
        availabilityPollGeneration.incrementAndGet()
        phase = Phase.WIRELESS
        wirelessHandoffRequested.set(false)
        wirelessTunnelReady.set(false)
        wirelessActiveReported.set(false)
        val generation = wirelessGeneration.incrementAndGet()
        if (waitForWirelessPrerequisites(generation)) return
        executor.execute {
            runWireless(generation)
        }
    }

    private fun waitForWirelessPrerequisites(generation: Int): Boolean {
        when (headUnitNetworkAdapter.readiness(config.networkRequest.mode)) {
            HeadUnitNetworkReadiness.WIFI_DISABLED -> {
                waitForWifi(generation)
                return true
            }
            HeadUnitNetworkReadiness.LOCATION_DISABLED -> {
                onStatus(CarPlayStatus.WaitingForSystemLocation)
                return true
            }
            HeadUnitNetworkReadiness.MANUAL_HOTSPOT_NOT_READY -> {
                onStatus(CarPlayStatus.WaitingForManualHotspot)
                return true
            }
            HeadUnitNetworkReadiness.READY -> Unit
        }
        when (wirelessBluetoothAdapter.readiness()) {
            WirelessBluetoothReadiness.DISABLED -> {
                onStatus(CarPlayStatus.WaitingForBluetooth)
                scheduleWirelessPrerequisiteCheck(generation)
                return true
            }
            WirelessBluetoothReadiness.READY,
            WirelessBluetoothReadiness.UNAVAILABLE,
            -> Unit
        }
        return false
    }

    @Synchronized
    private fun waitForWifi(generation: Int) {
        if (isStaleWirelessRun(generation)) return
        stopWaitingForWifi()
        val resumeIfReady = {
            synchronized(this) {
                if (wifiStateObservation != null && !isStaleWirelessRun(generation) &&
                    headUnitNetworkAdapter.readiness(config.networkRequest.mode) != HeadUnitNetworkReadiness.WIFI_DISABLED
                ) {
                    startWireless()
                }
            }
        }
        try {
            wifiStateObservation = observeHeadUnitWifiState(appContext, resumeIfReady)
        } catch (error: RuntimeException) {
            fail(error, CarPlayFailureStage.WIRELESS_NETWORK, CarPlayFailureKind.NETWORK_SETUP)
            return
        }
        onStatus(CarPlayStatus.WaitingForWifi)
        // A user can enable Wi-Fi between the initial readiness check and registration.
        mainHandler.post { resumeIfReady() }
    }

    private fun stopWaitingForWifi() {
        val observation = wifiStateObservation
        wifiStateObservation = null
        observation?.close()
    }

    private fun scheduleWirelessPrerequisiteCheck(generation: Int) {
        mainHandler.postDelayed(
            {
                if (
                    !closed &&
                    phase == Phase.WIRELESS &&
                    generation == wirelessGeneration.get()
                ) {
                    startWireless()
                }
            },
            WIRELESS_PREREQUISITE_RECHECK_MILLIS,
        )
    }

    private fun runWireless(generation: Int) {
        var failureStage = CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY
        var retriedIpv4 = false
        try {
            closeWirelessStack()
            if (
                closed ||
                phase != Phase.WIRELESS ||
                generation != wirelessGeneration.get()
            ) {
                return
            }

            if (waitForWirelessPrerequisites(generation)) return
            if (
                wirelessBluetoothAdapter.readiness() ==
                WirelessBluetoothReadiness.UNAVAILABLE
            ) {
                throw CarPlayFailureException(
                    CarPlayFailure(
                        stage = CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY,
                        kind = CarPlayFailureKind.BACKEND_UNAVAILABLE,
                        detail = "Wireless Bluetooth adapter is unavailable",
                        wirelessBackend = wirelessBluetoothAdapter.backend,
                    ),
                )
            }
            onStatus(CarPlayStatus.WaitingForPairedIphone)
            val preferredAddress = config.preferredWirelessDeviceAddress
            val selectedDevices =
                if (preferredAddress.isNullOrBlank()) {
                    wirelessBluetoothAdapter.devices(
                        BLUETOOTH_DISCOVERY_TIMEOUT_MILLIS,
                        WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
                    )
                } else {
                    val selected = resolveSelectedWirelessCarPlayDevice(
                        address = preferredAddress,
                        lookup = wirelessBluetoothAdapter.findDevice(
                            address = preferredAddress,
                            timeoutMillis = BLUETOOTH_DISCOVERY_TIMEOUT_MILLIS,
                            endpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
                        ),
                        backend = wirelessBluetoothAdapter.backend,
                    )
                    if (selected == null) {
                        scheduleWirelessPrerequisiteCheck(generation)
                        return
                    }
                    listOf(selected)
                }
            if (selectedDevices.isEmpty()) {
                scheduleWirelessPrerequisiteCheck(generation)
                return
            }
            debugLog(
                "wireless Bluetooth adapter=${wirelessBluetoothAdapter.label} " +
                    "candidates=${selectedDevices.size}",
            )
            debugLog("wireless bring-up generation=$generation starting")

            val mfi = mfiAuthenticator
                ?: throw IOException("MFi coprocessor client is unavailable")
            failureStage = CarPlayFailureStage.WIRELESS_NETWORK
            onStatus(CarPlayStatus.StartingHotspot)
            val preparation = synchronized(wirelessNetworkLock) {
                if (isStaleWirelessRun(generation)) return
                CarPlayNetworkPreparation { acquireWirelessNetwork(generation, mfi) }
                    .also { networkPreparation = it }
            }
            failureStage = CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT
            var bluetoothBootstrap = try {
                connectWirelessBluetoothDevices(selectedDevices, generation)
            } catch (error: Exception) {
                preservePreparedWirelessNetworkForRetry(preparation, generation)
                throw error
            }
            failureStage = CarPlayFailureStage.WIRELESS_NETWORK
            val preparedLease = claimPreparedWirelessNetwork(preparation, generation) ?: return
            val hotspotInfo = preparedLease.endpoint
            val hotspotCredentials = hotspotInfo.credentials
            if (isStaleWirelessRun(generation)) {
                closeWirelessStack()
                return
            }
            val availableAddresses = headUnitNetworkAddresses(hotspotInfo)
            val ipv4Addresses = availableAddresses.filterIsInstance<Inet4Address>()
            val dualStack = ipv4Addresses.isNotEmpty() && ipv4Addresses.size < availableAddresses.size
            val useLearnedIpv4 = dualStack && prefersWirelessIpv4()
            if (useLearnedIpv4) debugLog("wireless AirPlay using saved IPv4 network preference")
            var listenerAddresses: List<InetAddress> = if (useLearnedIpv4) ipv4Addresses else availableAddresses
            while (true) {
                failureStage = CarPlayFailureStage.WIRELESS_NETWORK
                val hostAddress = listenerAddresses.first()
                val hostAddressText = hostAddressText(hostAddress)
                val deviceIdentifier = hotspotInfo.bssid ?: airPlayConfig.deviceId
                debugLog(
                    "wireless hotspot backend=${hotspotInfo.backend.label} " +
                        "iface=${hotspotInfo.interfaceName ?: "unknown"} " +
                        "band=${hotspotInfo.bandLabel} channel=${hotspotInfo.channel} " +
                        "frequency=${hotspotInfo.frequencyMHz?.toString() ?: "unknown"}MHz " +
                        "host=$hostAddressText bssid=${hotspotInfo.bssid ?: "unavailable"}",
                )
                onStatus(
                    CarPlayStatus.HotspotReady(
                        ssid = hotspotCredentials.ssid,
                        band = hotspotInfo.bandLabel,
                        channel = hotspotInfo.channel,
                        bssid = deviceIdentifier,
                        address = hostAddressText,
                        backend = hotspotInfo.backend.label,
                    ),
                )
                val hostBluetoothMac = bluetoothBootstrap.accessoryBluetoothMac
                val wirelessAirPlayConfig = airPlayConfig.copy(
                    deviceId = deviceIdentifier,
                    btMac = hostBluetoothMac,
                    wirelessAudio = true,
                )

                onStatus(CarPlayStatus.AttachingNetwork)
                val service = awaitVpnService()
                    ?: throw IOException("Could not bind the CarPlay AirPlay service")
                when (
                    val result = service.attachWireless(
                        bindAddresses = listenerAddresses,
                        config = wirelessAirPlayConfig,
                        identity = identity,
                        pairings = pairings,
                        mfi = mfi,
                        listener = if (retriedIpv4) ipv4RetryListener(generation, bluetoothBootstrap.channel) else sessionListener,
                        media = media,
                    )
                ) {
                    CarPlayVpnService.AttachResult.Started -> Unit
                    CarPlayVpnService.AttachResult.AlreadyStarted ->
                        throw IOException("Wireless AirPlay transport is already attached")
                    is CarPlayVpnService.AttachResult.Failed ->
                        throw IOException(result.message)
                }
                debugLog(
                    "wireless AirPlay listener attached addresses=${listenerAddresses.map(::hostAddressText)} " +
                        "port=${airPlayConfig.port}",
                )
                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack()
                    return
                }

                bonjourHandoff.awaitClosed()
                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack()
                    return
                }
                val bonjourClient = CarPlayBonjour(
                    context = appContext,
                    config = wirelessAirPlayConfig,
                    identity = identity,
                    advertisedHost = hostAddress.hostAddress,
                    useInterfaceMdns = true,
                    onEvent = { event -> debugLog("wireless bonjour: $event") },
                    additionalAddresses = listenerAddresses.drop(1),
                )
                bonjour.set(bonjourClient)
                bonjourClient.start()
                debugLog("wireless Bonjour services started")
                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack()
                    return
                }

                val channel = bluetoothBootstrap.channel
                val identification = iap2Identification.copy(
                    wireless = Iap2WirelessIdentification(hostBluetoothMac, hotspotCredentials.ssid),
                )
                val endpoint = Iap2WirelessCarPlayEndpoint(
                    ssid = hotspotCredentials.ssid,
                    passphrase = hotspotCredentials.passphrase,
                    channel = hotspotInfo.channel,
                    security = hotspotCredentials.security.toIap2Security(),
                    ipAddresses = listenerAddresses.map(::hostAddressText),
                    airPlayPort = airPlayConfig.port,
                    deviceIdentifier = deviceIdentifier,
                    publicKey = identity.publicKeyHex,
                    sourceVersion = airPlayConfig.sourceVersion,
                )
                wirelessIdentification = identification
                wirelessAirPlayEndpoint = endpoint
                media.setIapTunnelHandler(::startWirelessTunnelControl)

                failureStage = CarPlayFailureStage.WIRELESS_CONTROL
                onStatus(CarPlayStatus.RunningWireless)
                debugLog("wireless Bluetooth iAP2 control starting")
                val startSessionTimeoutMillis = wirelessStartSessionTimeoutMillis(
                    backend = hotspotInfo.backend,
                    retriedIpv4 = retriedIpv4,
                    useLearnedIpv4 = useLearnedIpv4,
                    dualStack = dualStack,
                )
                debugLog(
                    "wireless AirPlay start-session timeout=" +
                        "${startSessionTimeoutMillis ?: "none"}ms backend=${hotspotInfo.backend.label}",
                )
                val result = try {
                    Iap2WirelessControlClient(
                        session = channel,
                        mfi = Iap2MfiAuthenticationClient(mfi),
                    ).run(
                        identification = identification,
                        endpoint = endpoint,
                        bringUpTimeoutMillis = CONTROL_BRING_UP_TIMEOUT_MILLIS,
                        locationProvider = locationProvider,
                        vehicleStatusSource = vehicleStatusSource,
                        onReady = { activateMediaRemote(channel) },
                        onStopped = { deactivateMediaRemote(channel) },
                        onIncoming = ::onIap2Incoming,
                        startSessionTimeoutMillis = startSessionTimeoutMillis,
                        waitForStartSessionRequest = retriedIpv4,
                        onStartSessionTimeout = {
                            if (!isStaleWirelessRun(generation) && service.detachUnconnectedWireless()) {
                                throw AirPlayStartupTimeout()
                            }
                        },
                        onProgress = diagnosticProgress(),
                    )
                } catch (timeout: AirPlayStartupTimeout) {
                    if (isStaleWirelessRun(generation)) {
                        closeWirelessStack()
                        return
                    }
                    if (retriedIpv4 || useLearnedIpv4) {
                        throw airPlayStartupFailure(ipv4 = true, cause = timeout)
                    }
                    val retryDevice = bluetoothDevice ?: throw airPlayStartupFailure(ipv4 = false, cause = timeout)
                    closeWirelessTransport(service = null)
                    if (isStaleWirelessRun(generation)) {
                        closeWirelessStack()
                        return
                    }
                    failureStage = CarPlayFailureStage.WIRELESS_NETWORK
                    val liveAddresses = try {
                        headUnitNetworkAddresses(hotspotInfo).filterIsInstance<Inet4Address>()
                    } catch (failure: HeadUnitNetworkException) {
                        throw airPlayStartupFailure(ipv4 = false, cause = failure)
                    }
                    val sameGroup = hotspotInfo.backend != HeadUnitNetworkBackend.WIFI_DIRECT ||
                        preparedLease.isValidForReuse(HeadUnitNetworkDeadline.afterMillis(WIRELESS_RETRY_NETWORK_CHECK_MILLIS))
                    if (networkLease !== preparedLease || !sameGroup || liveAddresses != ipv4Addresses) {
                        throw airPlayStartupFailure(ipv4 = false, cause = timeout)
                    }
                    debugLog("wireless AirPlay TCP timed out; retrying IPv4 on the existing network")
                    retriedIpv4 = true
                    listenerAddresses = liveAddresses
                    failureStage = CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT
                    bluetoothBootstrap = connectWirelessBluetoothDevices(listOf(retryDevice), generation)
                    continue
                }
                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack()
                    return
                }
                when (result.terminal) {
                    Iap2WirelessControlTerminal.CHANNEL_CLOSED -> {
                        debugLog(
                            "wireless RFCOMM EOF: iap2State=${result.stage} " +
                                "wirelessCarPlayAvailable=${result.wirelessCarPlayAvailableSeen} " +
                                "transportIdentifier=${result.transportNotificationSeen} " +
                                "carPlayStartSessions=${result.carPlayStartSessionsSent} " +
                                "postTransportConfigs=${result.postTransportWiFiConfigurationsSent} " +
                                "handoffRequested=${wirelessHandoffRequested.get()} " +
                                "tunnelReady=${wirelessTunnelReady.get()} " +
                                "wirelessActive=${wirelessActiveReported.get()}",
                        )
                        if (!wirelessActiveReported.get()) {
                            val handoffInProgress = isWirelessHandoffInProgress(
                                handoffRequested = wirelessHandoffRequested.get(),
                                tunnelActive = wirelessTunnelChannel != null,
                                sessionActive = activeSession != null,
                            )
                            if (!handoffInProgress) {
                                throw CarPlayFailureException(
                                    CarPlayFailure(
                                        stage = CarPlayFailureStage.WIRELESS_IAP2_READY,
                                        kind = CarPlayFailureKind.IAP2_READY,
                                        detail =
                                            "Wireless CarPlay control channel closed before " +
                                                "tunnel iAP2 ready",
                                        wirelessBackend = wirelessBluetoothAdapter.backend,
                                    ),
                                )
                            }
                            debugLog(
                                "wireless Bluetooth bootstrap closed during handoff; " +
                                    "keeping the Wi-Fi AirPlay tunnel alive",
                            )
                        }
                    }
                }
                return
            }
        } catch (error: Throwable) {
            if (closed || generation != wirelessGeneration.get()) {
                return
            }
            if (wirelessActiveReported.get() && error !is Error) {
                debugLog("wireless RFCOMM control ended after tunnel handoff: ${error.message}")
            } else {
                debugLog("wireless bring-up failed", error)
                val retryFailed = retriedIpv4 && !networkServedSession && error is Exception &&
                    (error as? CarPlayFailureException)?.failure?.requiresUserAction != true
                closeWirelessStack(
                    retainNetworkForRetry =
                        failureStage == CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT,
                )
                if (error is Error) throw error
                when ((error as? CarPlayFailureException)?.failure?.networkReason) {
                    HeadUnitNetworkFailureReason.MANUAL_HOTSPOT_NOT_READY -> {
                        onStatus(CarPlayStatus.WaitingForManualHotspot)
                        return
                    }
                    HeadUnitNetworkFailureReason.LOCATION_DISABLED -> {
                        onStatus(CarPlayStatus.WaitingForSystemLocation)
                        return
                    }
                    else -> Unit
                }
                fail(if (retryFailed) airPlayStartupFailure(ipv4 = true, cause = error) else error, failureStage)
            }
        }
    }

    private fun airPlayStartupFailure(ipv4: Boolean, cause: Throwable): CarPlayFailureException =
        CarPlayFailureException(
            CarPlayFailure(
                stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                kind = if (ipv4) CarPlayFailureKind.AIRPLAY_IPV4_FAILED else CarPlayFailureKind.AIRPLAY_START_TIMEOUT,
                detail = if (ipv4) "Wireless AirPlay IPv4 attempt failed: ${cause.message}"
                else "Wireless AirPlay TCP timed out; the original network could not be reused",
            ),
            cause,
        )

    private fun startWirelessTunnelControl(stream: BlockingDuplexByteStream): Boolean {
        if (closed || config.transport != CarPlayTransport.WIRELESS) return false
        val identification = wirelessIdentification ?: return false
        val endpoint = wirelessAirPlayEndpoint ?: return false
        val mfi = mfiAuthenticator ?: return false
        debugLog("wireless type-130 tunnel data stream accepted")
        val channel = try {
            Iap2Session.openTunnel(
                stream,
                traceContext = "wireless-tunnel",
                onTrace = iap2Trace,
            )
        } catch (error: Throwable) {
            debugLog("Could not open the tunneled iAP2 link", error)
            return false
        }
        wirelessTunnelChannel = channel
        val generation = wirelessGeneration.get()
        debugLog("wireless iAP2 tunnel control starting")
        return try {
            tunnelExecutor.execute {
                try {
                    val result = Iap2WirelessControlClient(
                        session = channel,
                        mfi = Iap2MfiAuthenticationClient(mfi),
                    ).run(
                        identification = identification,
                        endpoint = endpoint,
                        bringUpTimeoutMillis = Iap2WirelessControlClient.NO_TIMEOUT_MILLIS,
                        locationProvider = locationProvider,
                        vehicleStatusSource = vehicleStatusSource,
                        onReady = {
                            activateMediaRemote(channel)
                            onWirelessTunnelReady(generation)
                        },
                        onStopped = { deactivateMediaRemote(channel) },
                        onIncoming = ::onIap2Incoming,
                        onProgress = diagnosticProgress("iAP tunnel "),
                    )
                    if (closed || generation != wirelessGeneration.get()) return@execute
                    when (result.terminal) {
                        Iap2WirelessControlTerminal.CHANNEL_CLOSED ->
                            fail(
                                CarPlayFailure(
                                    stage = CarPlayFailureStage.WIRELESS_TUNNEL,
                                    kind = CarPlayFailureKind.CHANNEL_CLOSED,
                                    detail = "Wireless iAP2 tunnel closed",
                                    wirelessBackend = wirelessBluetoothAdapter.backend,
                                ),
                            )
                    }
                } catch (error: Throwable) {
                    if (!closed && generation == wirelessGeneration.get()) {
                        debugLog("tunneled iAP2 control failed", error)
                        fail(
                            error = error,
                            defaultStage = CarPlayFailureStage.WIRELESS_TUNNEL,
                            defaultKind = CarPlayFailureKind.IO,
                        )
                    }
                } finally {
                    if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
                }
            }
            true
        } catch (error: Throwable) {
            if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
            closeBestEffort("tunneled iAP2 link") { channel.close() }
            debugLog("iAP2 tunnel executor rejected the link", error)
            false
        }
    }

    private fun onWirelessTunnelReady(generation: Int) {
        if (
            closed ||
            phase != Phase.WIRELESS ||
            generation != wirelessGeneration.get()
        ) {
            return
        }
        wirelessTunnelReady.set(true)
        debugLog(
            "wireless iAP2 tunnel ready; " +
                "handoffRequested=${wirelessHandoffRequested.get()}",
        )
        maybeCompleteWirelessHandoff()
    }

    private fun maybeCompleteWirelessHandoff() {
        if (!wirelessHandoffRequested.get() || !wirelessTunnelReady.get()) return
        if (!wirelessActiveReported.compareAndSet(false, true)) return
        val generation = wirelessGeneration.get()
        Thread(
            {
                if (
                    closed ||
                    phase != Phase.WIRELESS ||
                    generation != wirelessGeneration.get()
                ) {
                    return@Thread
                }
                completeWirelessBluetoothHandoff(generation)
                if (isStaleWirelessRun(generation)) return@Thread
                closeBluetoothBootstrapTransport()
                onStatus(CarPlayStatus.WirelessActive)
            },
            "geekplay-wireless-handoff",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun armWirelessHandoffWatchdog(generation: Int) {
        mainHandler.postDelayed(
            {
                if (
                    closed ||
                    phase != Phase.WIRELESS ||
                    generation != wirelessGeneration.get() ||
                    !wirelessHandoffRequested.get() ||
                    wirelessActiveReported.get()
                ) {
                    return@postDelayed
                }
                debugLog(
                    "wireless handoff timed out waiting for tunnel iAP2 readiness; " +
                        "continuing with Bluetooth iAP2",
                )
            },
            WIRELESS_HANDOFF_TIMEOUT_MILLIS,
        )
    }

    private fun closeBluetoothBootstrapTransport() {
        val activeCsm = csm
        csm = null
        if (activeCsm != null) closeBestEffort("wireless CSM") { activeCsm.close() }

        val activeStream = bluetoothStream
        bluetoothStream = null
        if (activeStream != null) closeBestEffort("wireless RFCOMM stream") { activeStream.close() }
        bluetoothDevice = null
    }

    private fun completeWirelessBluetoothHandoff(generation: Int) {
        if (airPlayConfig.disableAudioOutput) {
            debugLog("wireless handoff keeps OEM Bluetooth audio profiles")
            return
        }
        val device = bluetoothDevice ?: return
        val result = try {
            wirelessBluetoothAdapter.completeHandoff(
                device = device,
                isCancelled = { isStaleWirelessRun(generation) },
            )
        } catch (error: Exception) {
            debugLog("wireless Bluetooth handoff adapter failed", error)
            WirelessBluetoothHandoffResult.Skipped(
                error.message ?: error.javaClass.simpleName,
            )
        }
        val detail = when (result) {
            WirelessBluetoothHandoffResult.NotRequired -> "not_required"
            is WirelessBluetoothHandoffResult.Completed -> "completed ${result.detail}"
            is WirelessBluetoothHandoffResult.Skipped -> "skipped ${result.reason}"
        }
        debugLog(
            "wireless Bluetooth handoff adapter=${wirelessBluetoothAdapter.label} $detail",
        )
    }

    private fun startIphone() {
        availabilityPollGeneration.incrementAndGet()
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
                    pendingPermissionDeviceName = request.device.deviceName
                    permissionGrant.set(false)
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(request.device))
                }
                is IphoneUsbHost.PermissionRequest.Requested -> {
                    debugLog("wired iPhone USB permission requested")
                    pendingPermissionDeviceName = request.device.deviceName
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
        val resultDevice = when (result) {
            is IphoneUsbHost.PermissionResult.Granted -> result.device
            is IphoneUsbHost.PermissionResult.Denied -> result.device
        }
        if (resultDevice.deviceName != pendingPermissionDeviceName) {
            debugLog("ignoring stale wired iPhone USB permission result")
            return
        }
        when (result) {
            is IphoneUsbHost.PermissionResult.Granted -> {
                // The system broadcast and the polling fallback can both observe the grant.
                if (!permissionGrant.compareAndSet(false, true)) return
                pendingPermissionDeviceName = null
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
                if (!permissionGrant.compareAndSet(false, true)) return
                pendingPermissionDeviceName = null
                fail(
                    CarPlayFailure(
                        stage = CarPlayFailureStage.WIRED_USB_PERMISSION,
                        kind = CarPlayFailureKind.PERMISSION_DENIED,
                        detail = "iPhone USB permission was denied",
                    ),
                )
            }
        }
    }

    /** Some Android builds grant the dialog without delivering the permission broadcast. */
    private fun pollIphonePermission(device: UsbDevice) {
        val generation = ++permissionPollGeneration
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        var pollAttempt = 0
        val check = object : Runnable {
            override fun run() {
                if (closed || generation != permissionPollGeneration) return
                if (usbManager.hasPermission(device)) {
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(device))
                    return
                }
                if (System.nanoTime() >= deadlineNanos) {
                    if (permissionGrant.compareAndSet(false, true)) {
                        pendingPermissionDeviceName = null
                        fail(
                            CarPlayFailure(
                                stage = CarPlayFailureStage.WIRED_USB_PERMISSION,
                                kind = CarPlayFailureKind.PERMISSION_TIMEOUT,
                                detail =
                                    "iPhone USB permission was not granted; " +
                                        "tap Reconnect iPhone to retry",
                            ),
                        )
                    }
                    return
                }
                pollAttempt++
                mainHandler.postDelayed(this, permissionPollDelayMillis(pollAttempt))
            }
        }
        mainHandler.postDelayed(check, permissionPollDelayMillis(pollAttempt))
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
                doRequestIphonePermission(device)
            }
            else -> Unit
        }
    }

    private fun onIphoneDetached(device: UsbDevice) {
        if (closed) return
        // The previous device is cleared before re-enumeration; only a newly owned device matches.
        val ownedDeviceName = wiredDataDeviceName ?: pendingPermissionDeviceName
        if (device.deviceName != ownedDeviceName) return
        wiredDataDeviceName = null
        pendingPermissionDeviceName = null
        permissionGrant.set(true)
        permissionPollGeneration++
        availabilityPollGeneration.incrementAndGet()
        debugLog("Wired iPhone disconnected")
        uiCallbacks.get()?.reportStatus?.invoke(CarPlayStatus.WiredDeviceDetached)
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
        wiredDataDeviceName = device.deviceName
        phase = Phase.DATAPATHS
        debugLog("wired opening iPhone USB data paths")
        onStatus(CarPlayStatus.SelectingConfiguration)
        onStatus(CarPlayStatus.OpeningDataPaths)
        iphoneHost.openIap2UsbSessionAsync(device, executor) { result ->
            when (result) {
                is IphoneUsbHost.Iap2SessionResult.Connected -> {
                    try {
                        runStack(result.session, result.ncm)
                    } catch (error: Throwable) {
                        result.session.close()
                        result.ncm.close()
                        fail(error)
                    }
                }
                is IphoneUsbHost.Iap2SessionResult.Failed -> fail(result.error)
            }
        }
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
            val csm = Iap2Session.open(
                carkit,
                traceContext = "wired",
                onTrace = iap2Trace,
            )
            this.csm = csm
            debugLog("wired iAP2 CSM channel opened")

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

            val mfi = mfiAuthenticator
                ?: throw IphoneUsbException.DeviceUnavailable("MFi coprocessor client is unavailable")
            val endpoint = Iap2WiredCarPlayEndpoint(
                ipv6Addresses = listOf(config.linkLocal),
                airPlayPort = airPlayConfig.port,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                deviceIdentifier = ncmHostMac.macString(),
            )
            wiredEndpoint = endpoint
            onStatus(CarPlayStatus.RunningControl)
            debugLog("wired iAP2 control starting")
            val result = Iap2WiredControlClient(csm, Iap2MfiAuthenticationClient(mfi)).run(
                identification = iap2Identification,
                endpoint = endpoint,
                availableCurrentMilliAmps = config.availableCurrentMilliAmps,
                bringUpTimeoutMillis = CONTROL_BRING_UP_TIMEOUT_MILLIS,
                locationProvider = locationProvider,
                vehicleStatusSource = vehicleStatusSource,
                onReady = { activateMediaRemote(csm) },
                onStopped = { deactivateMediaRemote(csm) },
                onIncoming = ::onIap2Incoming,
                onProgress = diagnosticProgress("wired "),
            )
            onStatus(
                when (result.terminal) {
                    Iap2WiredControlTerminal.CHANNEL_CLOSED ->
                        CarPlayStatus.Failed(
                            CarPlayFailure(
                                stage = CarPlayFailureStage.WIRED_CONTROL,
                                kind = CarPlayFailureKind.CHANNEL_CLOSED,
                                detail = "CarPlay control channel closed",
                            ),
                        )
                },
            )
        } catch (error: Throwable) {
            debugLog("wired bring-up failed", error)
            if (!ncmOwnedLocally) vpnService?.detach()
            fail(error)
        } finally {
            wiredEndpoint = null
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

    private fun isBluetoothHandoffCommand(type: String): Boolean =
        type.equals("disableBluetooth", ignoreCase = true) ||
            type.equals("disable-bluetooth", ignoreCase = true)

    private fun acquireWirelessNetwork(
        generation: Int,
        mfi: MfiAuthenticator,
    ): HeadUnitNetworkLease {
        val request = config.networkRequest.let { network ->
            if (network.mode == HeadUnitNetworkMode.WIFI_DIRECT) {
                network.copy(credentials = iap2WifiDirectCredentials(mfi.readCertificate()))
            } else {
                network
            }
        }
        val timeoutMillis = when (request.mode) {
            HeadUnitNetworkMode.WIFI_DIRECT -> WIFI_P2P_START_TIMEOUT_MILLIS
            // The user has already enabled the hotspot; only allow time for its interface to settle.
            HeadUnitNetworkMode.MANUAL_HOTSPOT -> MANUAL_HOTSPOT_INTERFACE_TIMEOUT_MILLIS
            else -> HOTSPOT_START_TIMEOUT_MILLIS
        }
        return try {
            debugLog(
                "head-unit network adapter=${headUnitNetworkAdapter.label} " +
                    "mode=${request.mode}",
            )
            networkOwner.acquire(
                request = request,
                deadline = HeadUnitNetworkDeadline.afterMillis(timeoutMillis),
                onEvent = { debugLog(it) },
            )
        } catch (failure: Exception) {
            if (isStaleWirelessRun(generation)) throw failure
            val releaseFailed =
                (failure as? HeadUnitNetworkException)?.reason == HeadUnitNetworkFailureReason.RELEASE_FAILED
            val detail = failure.message ?: failure.javaClass.simpleName
            throw CarPlayFailureException(
                failure = CarPlayFailure(
                    stage = CarPlayFailureStage.WIRELESS_NETWORK,
                    kind = if (releaseFailed) CarPlayFailureKind.NETWORK_RELEASE else CarPlayFailureKind.NETWORK_SETUP,
                    detail = if (releaseFailed) detail else "Could not establish ${request.mode.name} hotspot: $detail",
                    wirelessBackend = wirelessBluetoothAdapter.backend,
                    causeType = failure.javaClass.name,
                    networkReason = (failure as? HeadUnitNetworkException)?.reason,
                ),
                cause = failure,
            )
        }
    }

    private fun preservePreparedWirelessNetworkForRetry(
        preparation: CarPlayNetworkPreparation,
        generation: Int,
    ) {
        try {
            if (claimPreparedWirelessNetwork(preparation, generation) != null) {
                debugLog("wireless network prepared before Bluetooth failure; retaining for retry")
            }
        } catch (error: Throwable) {
            if (error is Error) throw error
            if (isStaleWirelessRun(generation)) return
            debugLog(
                "wireless network preparation also failed while Bluetooth connection ended",
                error,
            )
        }
    }

    private fun claimPreparedWirelessNetwork(
        preparation: CarPlayNetworkPreparation,
        generation: Int,
    ): HeadUnitNetworkLease? {
        val preparedLease = preparation.await()
        val adopted = synchronized(wirelessNetworkLock) {
            if (networkPreparation !== preparation || isStaleWirelessRun(generation)) {
                false
            } else {
                networkLease = preparedLease
                networkPreparation = null
                true
            }
        }
        if (!adopted) {
            preparedLease.close()
            return null
        }
        return preparedLease
    }

    private fun isStaleWirelessRun(generation: Int): Boolean =
        closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get()

    private fun connectWirelessBluetoothDevices(
        devices: List<WirelessBluetoothDevice>,
        generation: Int,
    ): WirelessBluetoothBootstrap {
        var lastFailure: Exception? = null
        for ((index, device) in devices.withIndex()) {
            if (isStaleWirelessRun(generation)) {
                throw IOException("Wireless Bluetooth connection was cancelled")
            }
            onStatus(CarPlayStatus.ConnectingBluetooth)
            debugLog(
                "wireless Bluetooth attempt=${index + 1}/${devices.size} " +
                    "adapter=${wirelessBluetoothAdapter.label} " +
                    "name=${device.name.ifBlank { "unknown" }} address=${device.address}",
            )
            try {
                val connection = wirelessBluetoothAdapter.connect(
                    device = device,
                    endpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL,
                )
                bluetoothStream = connection.stream
                if (isStaleWirelessRun(generation)) {
                    throw IOException("Wireless Bluetooth connection was cancelled")
                }
                debugLog(
                    "wireless Bluetooth connected adapter=${wirelessBluetoothAdapter.label} " +
                        "address=${device.address}",
                )
                val channel = try {
                    Iap2Session.openWireless(
                        connection.stream,
                        traceContext = "wireless-bluetooth",
                        onTrace = iap2Trace,
                    ).also { csm = it }.also { opened ->
                        // A writable RFCOMM socket proves nothing: the iPhone must still start iAP2.
                        // Without this bound wait an unresponsive phone (for example a head unit
                        // whose Bluetooth daemon never forwards the SPP channel) only surfaces
                        // after the five-minute control bring-up budget.
                        if (!opened.awaitReady(WIRELESS_IAP2_READY_TIMEOUT_MILLIS)) {
                            throw IOException(
                                "iPhone did not start iAP2 over Bluetooth within " +
                                    "${WIRELESS_IAP2_READY_TIMEOUT_MILLIS}ms",
                            )
                        }
                        debugLog("wireless iAP2 link ready address=${device.address}")
                    }
                } catch (error: Throwable) {
                    if (error is Error) throw error
                    throw CarPlayFailureException(
                        failure = CarPlayFailure(
                            stage = CarPlayFailureStage.WIRELESS_IAP2_READY,
                            kind = CarPlayFailureKind.IAP2_READY,
                            detail =
                                error.message
                                    ?: "Could not open wireless iAP2 control channel",
                            wirelessBackend = wirelessBluetoothAdapter.backend,
                            causeType = error.javaClass.name,
                        ),
                        cause = error,
                    )
                }
                bluetoothDevice = device
                debugLog("wireless iAP2 CSM channel opened address=${device.address}")
                return WirelessBluetoothBootstrap(
                    channel = channel,
                    accessoryBluetoothMac = connection.accessoryBluetoothMac,
                )
            } catch (error: Exception) {
                closeBluetoothBootstrapTransport()
                if (isStaleWirelessRun(generation)) throw error
                if (!mayTryNextWirelessBluetoothDevice(error)) throw error
                lastFailure = error
                debugLog(
                    "wireless Bluetooth attempt failed address=${device.address}",
                    error,
                )
            }
        }
        lastFailure?.let { throw it }
        throw IOException(
            "Could not open iAP2 over ${wirelessBluetoothAdapter.label} with any of " +
                "${devices.size} candidate devices",
            lastFailure,
        )
    }

    private fun closeWirelessStack(
        service: CarPlayVpnService? = vpnService,
        retainNetworkForRetry: Boolean = false,
    ) {
        val displayChange = retainWirelessNetworkOnClose
        var retiringBonjour = if (displayChange) bonjour.getAndSet(null) else null
        try {
            // The old TCP listeners must still close before the replacement runtime starts.
            closeWirelessTransport(service)
            val (pendingNetwork, activeNetworkLease) = synchronized(wirelessNetworkLock) {
                (networkPreparation to networkLease).also {
                    networkPreparation = null
                    networkLease = null
                }
            }
            if (pendingNetwork != null) closeBestEffort("pending wireless network") { pendingNetwork.close() }
            if (activeNetworkLease != null) {
                val retained = if (displayChange) {
                    networkOwner.retainForDisplayChange(activeNetworkLease)
                } else {
                    (networkServedSession || retainNetworkForRetry) && networkOwner.retainForReconnect(activeNetworkLease)
                }
                if (displayChange && retained) {
                    retiringBonjour?.let { closing -> bonjourHandoff.retire { closeBonjour(closing) } }
                    retiringBonjour = null
                }
                if (retained) {
                    val reason = if (displayChange) "display reconfiguration"
                    else if (networkServedSession) "session teardown" else "Bluetooth bootstrap failure"
                    debugLog("wireless network retained for up to ${networkOwner.retentionWindowMillis / 1_000}s after $reason")
                } else {
                    retiringBonjour?.let(::closeBonjour)
                    retiringBonjour = null
                    bonjourHandoff.awaitClosed()
                    activeNetworkLease.close().failures.forEach { failure ->
                        debugLog("head-unit network restore failed resource=${failure.resource}: ${failure.detail}")
                    }
                }
            }
        } finally {
            retiringBonjour?.let(::closeBonjour)
            networkServedSession = false
        }
    }

    private fun closeWirelessTransport(service: CarPlayVpnService?) {
        media.setIapTunnelHandler(null)
        val activeTunnel = wirelessTunnelChannel
        wirelessTunnelChannel = null
        if (activeTunnel != null) closeBestEffort("tunneled iAP2 link") { activeTunnel.close() }

        closeBluetoothBootstrapTransport()

        bonjour.getAndSet(null)?.let(::closeBonjour)

        if (service != null) closeBestEffort("AirPlay service") { service.detach() }

        wirelessIdentification = null
        wirelessAirPlayEndpoint = null
        wirelessHandoffRequested.set(false)
        wirelessTunnelReady.set(false)
        wirelessActiveReported.set(false)
    }

    private fun closeBonjour(ads: CarPlayBonjour) = closeBestEffort("Bonjour") { ads.close() }

    private fun hostAddressText(address: InetAddress): String {
        val text = address.hostAddress?.substringBefore('%')
        if (text.isNullOrBlank()) {
            throw IOException("LocalOnlyHotspot host address is unavailable")
        }
        return text
    }

    private fun closeBestEffort(name: String, close: () -> Unit) {
        try {
            close()
        } catch (error: Throwable) {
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
                mfi = mfiAuthenticator,
                listener = sessionListener,
                media = media,
            )
        } catch (error: Throwable) {
            ncm.close()
            fail(error, CarPlayFailureStage.AIRPLAY_TRANSPORT)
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
                fail(
                    CarPlayFailure(
                        stage = CarPlayFailureStage.AIRPLAY_TRANSPORT,
                        kind = CarPlayFailureKind.NETWORK_SETUP,
                        detail = result.message,
                    ),
                )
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
        listOfNotNull(permissionCloseable, attachCloseable, detachCloseable).forEach {
            try {
                it.close()
            } catch (_: Exception) {
                // Receiver is already unregistered.
            }
        }
        permissionCloseable = null
        attachCloseable = null
        detachCloseable = null
    }

    private fun fail(
        error: Throwable,
        defaultStage: CarPlayFailureStage = failureStageForPhase(),
        defaultKind: CarPlayFailureKind = failureKind(error),
    ) {
        if (closed) return
        val failure = when (error) {
            is CarPlayFailureException -> error.failure
            is WirelessBluetoothConnectException -> CarPlayFailure(
                stage = when (error.kind) {
                    WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                    WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED,
                    ->
                        CarPlayFailureStage.WIRELESS_BLUETOOTH_DISCOVERY
                    WirelessBluetoothFailureKind.TRANSPORT_CONNECT ->
                        CarPlayFailureStage.WIRELESS_BLUETOOTH_TRANSPORT
                },
                kind = when (error.kind) {
                    WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
                    WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED,
                    ->
                        CarPlayFailureKind.DEVICE_DISCOVERY
                    WirelessBluetoothFailureKind.TRANSPORT_CONNECT ->
                        CarPlayFailureKind.TRANSPORT_CONNECT
                },
                detail = error.message ?: error.javaClass.simpleName,
                wirelessBackend = error.backend,
                causeType = error.cause?.javaClass?.name ?: error.javaClass.name,
            )
            else -> CarPlayFailure(
                stage = defaultStage,
                kind = defaultKind,
                detail = error.message ?: error.javaClass.simpleName,
                wirelessBackend =
                    wirelessBluetoothAdapter.backend.takeIf {
                        defaultStage.name.startsWith("WIRELESS_")
                    },
                causeType = error.javaClass.name,
            )
        }
        fail(failure)
    }

    private fun fail(failure: CarPlayFailure) {
        if (closed) return
        onStatus(CarPlayStatus.Failed(failure))
    }

    private fun failureStageForPhase(): CarPlayFailureStage = when (phase) {
        Phase.IDLE,
        Phase.MFI,
        -> CarPlayFailureStage.MFI_AUTHENTICATION
        Phase.WIRELESS -> CarPlayFailureStage.WIRELESS_CONTROL
        Phase.IPHONE,
        Phase.REENUMERATION,
        Phase.DATAPATHS,
        -> CarPlayFailureStage.WIRED_USB_TRANSPORT
        Phase.CONTROL -> CarPlayFailureStage.WIRED_CONTROL
    }

    private fun failureKind(error: Throwable): CarPlayFailureKind = when (error) {
        is IOException -> CarPlayFailureKind.IO
        else -> CarPlayFailureKind.UNKNOWN
    }

    private fun debugLog(message: String) {
        Log.i(IphoneCarPlayConfiguration.TAG, message)
        forwardDebugLog(message)
    }

    private fun diagnosticProgress(prefix: String = ""): (String) -> Unit =
        if (config.diagnosticLoggingEnabled) {
            { message -> debugLog(prefix + message) }
        } else {
            {}
        }

    private fun forwardDebugLog(message: String) {
        try {
            uiCallbacks.get()?.listener?.onDebugLog(message)
        } catch (error: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", error)
        }
    }

    private fun debugLog(message: String, error: Throwable) {
        Log.w(IphoneCarPlayConfiguration.TAG, message, error)
        try {
            uiCallbacks.get()?.listener?.onDebugLog(
                "$message: ${error.javaClass.simpleName}${error.message?.let { ": $it" }.orEmpty()}",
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
                val callbacks = uiCallbacks.get()
                callbacks?.listener?.onDebugLog(status.debugLogMessage())
                callbacks?.reportStatus?.invoke(status)
            }
        }
    }

    private fun CarPlayStatus.debugLogMessage(): String = when (this) {
        CarPlayStatus.DiscoveringMfi ->
            "STEP mfi/start: loading bundled offline MFi assets"
        CarPlayStatus.MfiReady ->
            "STEP mfi/ready: MFi authentication provider is ready"
        CarPlayStatus.WaitingForWifi ->
            "STEP wifi/wait: waiting for Wi-Fi to be enabled"
        CarPlayStatus.WaitingForSystemLocation ->
            "STEP wifi/wait: waiting for system location services for the local-only hotspot"
        CarPlayStatus.WaitingForManualHotspot ->
            "STEP wifi/wait: no usable manual hotspot; waiting for user confirmation"
        CarPlayStatus.WaitingForBluetooth ->
            "STEP bt/wait: waiting for Bluetooth to be enabled"
        CarPlayStatus.StartingHotspot ->
            "STEP wifi/ap: starting the wireless CarPlay access point"
        is CarPlayStatus.HotspotReady ->
            "STEP wifi/ap-ready: backend=$backend band=$band channel=$channel " +
                "address=$address bssid=$bssid ssid=$ssid"
        CarPlayStatus.WaitingForPairedIphone ->
            "STEP bt/select: waiting for a paired or connected iPhone"
        CarPlayStatus.ConnectingBluetooth ->
            "STEP bt/rfcomm: connecting to the iPhone iAP2 RFCOMM service"
        CarPlayStatus.RunningWireless ->
            "STEP iap2/wireless: Bluetooth control loop running"
        CarPlayStatus.WirelessActive ->
            "STEP handoff/complete: tunnel iAP2 ready; Bluetooth bootstrap released"
        CarPlayStatus.DiscoveringIphone ->
            "STEP usb/discover: searching for an iPhone USB device"
        CarPlayStatus.WaitingForIphone ->
            "STEP usb/wait: iPhone USB device not present; polling"
        CarPlayStatus.RequestingIphonePermission ->
            "STEP usb/permission: requesting USB access to the iPhone"
        CarPlayStatus.WiredDeviceDetached -> "STEP usb/detached: wired iPhone disconnected"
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
        is CarPlayStatus.Failed ->
            "ERROR ${failure.stage}/${failure.kind}: ${failure.detail}"
    }

    companion object {
        private const val NOW_PLAYING_UPDATE = 0x5001
        private const val MEDIA_REMOTE_SEND_TIMEOUT_MILLIS = 2_000L
        private const val HID_REPORT_HOLD_MILLIS = 50L
        private const val BLUETOOTH_DISCOVERY_TIMEOUT_MILLIS = 3_000L
        private const val HOTSPOT_START_TIMEOUT_MILLIS = 60_000L
        private const val MANUAL_HOTSPOT_INTERFACE_TIMEOUT_MILLIS = 3_000L
        private const val WIFI_P2P_START_TIMEOUT_MILLIS = 20_000L
        private const val PAIR_TIMEOUT_MILLIS = 5 * 60_000L
        private const val VPN_CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val CONTROL_BRING_UP_TIMEOUT_MILLIS = 5 * 60_000L

        /** Bounded wait for the phone to start iAP2 on RFCOMM before any network work counts. */
        private const val WIRELESS_IAP2_READY_TIMEOUT_MILLIS = 10_000L
        private const val PERMISSION_POLL_TIMEOUT_MILLIS = 120_000L
        private const val DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS = 2_000L
        private const val WIRELESS_PREREQUISITE_RECHECK_MILLIS = 5_000L
        private const val WIRELESS_HANDOFF_TIMEOUT_MILLIS = 45_000L
        private const val WIRELESS_RETRY_NETWORK_CHECK_MILLIS = 1_000L
        private const val MAXIMUM_REENUMERATION_ATTEMPTS = 2
        private const val EXECUTOR_CLOSE_TIMEOUT_MILLIS = 2_000L
    }
}

internal fun permissionPollDelayMillis(attempt: Int): Long =
    when {
        attempt <= 0 -> 50L
        attempt == 1 -> 100L
        attempt == 2 -> 200L
        else -> 500L
    }

/**
 * Time budget for the iPhone to open the AirPlay TCP connection after it receives the endpoint.
 *
 * Hotspot backends have no public client-association signal, and iOS can take tens of seconds to
 * leave its current Wi-Fi and join the head-unit hotspot. Keep a longer first-attempt budget there
 * so a late join is not reported as an AirPlay failure. Wi-Fi Direct can keep the shorter budget
 * because its group join is much faster, and an IPv4 retry already runs on an established network.
 */
internal fun wirelessStartSessionTimeoutMillis(
    backend: HeadUnitNetworkBackend,
    retriedIpv4: Boolean,
    useLearnedIpv4: Boolean,
    dualStack: Boolean,
): Long? = when {
    retriedIpv4 -> WIRELESS_IPV4_START_TIMEOUT_MILLIS
    backend != HeadUnitNetworkBackend.WIFI_DIRECT -> WIRELESS_HOTSPOT_START_TIMEOUT_MILLIS
    useLearnedIpv4 -> WIRELESS_IPV4_START_TIMEOUT_MILLIS
    // The iPhone can keep the first AirPlay TCP dial alive for 30 seconds.
    dualStack -> WIRELESS_DUAL_STACK_START_TIMEOUT_MILLIS
    else -> null
}

private const val WIRELESS_DUAL_STACK_START_TIMEOUT_MILLIS = 35_000L
private const val WIRELESS_IPV4_START_TIMEOUT_MILLIS = 20_000L
private const val WIRELESS_HOTSPOT_START_TIMEOUT_MILLIS = 60_000L

private fun HeadUnitWifiSecurity.toIap2Security(): Iap2WirelessSecurity = when (this) {
    HeadUnitWifiSecurity.OPEN -> Iap2WirelessSecurity.NONE
    HeadUnitWifiSecurity.WPA2 -> Iap2WirelessSecurity.WPA_WPA2
    HeadUnitWifiSecurity.WPA3_TRANSITION -> Iap2WirelessSecurity.WPA3_TRANSITION
    HeadUnitWifiSecurity.WPA3 -> Iap2WirelessSecurity.WPA3_ONLY
}
