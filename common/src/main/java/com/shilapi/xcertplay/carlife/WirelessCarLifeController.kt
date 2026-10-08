package com.shilapi.xcertplay.carlife

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothException
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class WirelessCarLifeController(
    activity: Context,
    private val transport: CarLifeTransport,
    private val reportStatus: (CarLifeStatus) -> Unit,
    private val onProjectionView: (View?) -> Unit,
    private val sessionFactory: CarLifeSessionFactory = NativeCarLifeSessionFactory,
    private val networkFactory: CarLifeWirelessNetworkSessionFactory =
        defaultNetworkFactory(transport),
    private val sppFactory: CarLifeSppStreamFactory = PlatformCarLifeSppStreamFactory(),
    private val sppValidationOnly: Boolean = false,
    private val repairBluetoothAddress: String? = null,
) : CarLifeConnectionController {
    private val appContext = activity.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-wireless").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private var generation = 0
    @Volatile
    private var networkSession: CarLifeWirelessNetworkSession? = null
    @Volatile
    private var sppStream: BlockingDuplexByteStream? = null
    private var session: CarLifeSession? = null
    private var attached = false
    private var established = false
    private var running = false
    private var status: CarLifeStatus = CarLifeStatus.PreparingHotspot
    private var receiverRegistered = false
    @Volatile
    internal var lastWirelessStatus: Int? = null
        private set
    @Volatile
    internal var bluetoothAudioEnabled = false
        private set

    private val attemptTimeout = Runnable {
        if (closed.get() || status is CarLifeStatus.Failed || running) return@Runnable
        val failure = when (status) {
            CarLifeStatus.PreparingHotspot -> CarLifeFailureKind.HOTSPOT_UNAVAILABLE
            CarLifeStatus.StartingProtocol,
            CarLifeStatus.WaitingForWirelessPhone -> CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT
            CarLifeStatus.WaitingForWirelessSpp ->
                if (sppValidationOnly) {
                    CarLifeFailureKind.GOC_SPP_UNAVAILABLE
                } else {
                    CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT
                }
            else -> when {
                !attached -> CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT
                !established -> CarLifeFailureKind.PROTOCOL_TIMEOUT
                else -> CarLifeFailureKind.MEDIA_START_FAILED
            }
        }
        fail(failure, "Wireless CarLife timed out at ${status.javaClass.simpleName}")
    }

    private val networkCheck = Runnable {
        val attemptGeneration = generation
        val network = networkSession ?: return@Runnable
        if (closed.get() || status is CarLifeStatus.Failed) return@Runnable
        worker.execute {
            val ready = runCatching { network.isReady() }.getOrDefault(false)
            dispatch(attemptGeneration) {
                if (!ready) {
                    fail(
                        CarLifeFailureKind.NETWORK_DISCONNECTED,
                        "The head-unit hotspot is no longer available",
                    )
                } else {
                    scheduleNetworkCheck(NETWORK_MONITOR_INTERVAL_MILLIS)
                }
            }
        }
    }

    private val networkReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (closed.get() || status is CarLifeStatus.Failed) return
            scheduleNetworkCheck(NETWORK_SETTLE_MILLIS)
        }
    }

    init {
        require(transport != CarLifeTransport.USB_AOA) {
            "WirelessCarLifeController requires a wireless transport"
        }
        updateStatus(CarLifeStatus.PreparingHotspot)
        mainHandler.post(::beginAttempt)
    }

    override fun retry() {
        if (!closed.get()) beginAttempt()
    }

    override fun sendHardKey(keyCode: Int): Boolean =
        session?.sendHardKey(keyCode) == true

    override fun onResume() {
        session?.onResume()
    }

    override fun onPause() {
        session?.onPause()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        generation++
        resetWirelessControlState()
        clearTimeout()
        mainHandler.removeCallbacks(networkCheck)
        unregisterNetworkReceiver()
        closeSpp()
        closeSession()
        releaseNetwork()
        worker.shutdown()
    }

    private fun beginAttempt() {
        if (closed.get()) return
        generation++
        val attemptGeneration = generation
        clearTimeout()
        mainHandler.removeCallbacks(networkCheck)
        unregisterNetworkReceiver()
        closeSpp()
        closeSession()
        releaseNetwork()
        attached = false
        established = false
        running = false
        resetWirelessControlState()
        updateStatus(CarLifeStatus.PreparingHotspot)
        scheduleTimeout(NETWORK_TIMEOUT_MILLIS)

        if (sppValidationOnly) {
            clearTimeout()
            updateStatus(CarLifeStatus.StartingProtocol)
            scheduleTimeout(WIRELESS_DISCOVERY_TIMEOUT_MILLIS)
            worker.execute {
                runBootstrap(
                    attemptGeneration = attemptGeneration,
                    peerDeviceName = VALIDATION_DEVICE_NAME,
                    session = null,
                )
            }
            return
        }

        val nextNetwork = try {
            networkFactory.create(appContext)
        } catch (error: Throwable) {
            fail(
                CarLifeFailureKind.HOTSPOT_UNAVAILABLE,
                error.message ?: error.javaClass.simpleName,
            )
            return
        }
        networkSession = nextNetwork
        worker.execute {
            val result = runCatching {
                val info = nextNetwork.prepare(NETWORK_TIMEOUT_MILLIS)
                check(nextNetwork.isReady()) { "Head-unit wireless network is unavailable" }
                info
            }
            dispatch(attemptGeneration) {
                result.fold(
                    onSuccess = { info ->
                        if (transport == CarLifeTransport.WIFI_HOTSPOT) {
                            registerNetworkReceiver()
                            scheduleNetworkCheck(NETWORK_MONITOR_INTERVAL_MILLIS)
                        }
                        startProtocolAttempt(attemptGeneration, info.peerDeviceName)
                    },
                    onFailure = { error ->
                        fail(
                            CarLifeFailureKind.HOTSPOT_UNAVAILABLE,
                            error.message ?: error.javaClass.simpleName,
                        )
                    },
                )
            }
        }
    }

    private fun startProtocolAttempt(attemptGeneration: Int, peerDeviceName: String?) {
        if (closed.get() || generation != attemptGeneration) return
        clearTimeout()
        updateStatus(CarLifeStatus.StartingProtocol)
        val wifiDirectDeviceName = if (transport == CarLifeTransport.WIFI_DIRECT) {
            peerDeviceName?.takeIf(String::isNotBlank) ?: run {
                fail(
                    CarLifeFailureKind.HOTSPOT_UNAVAILABLE,
                    "Wi-Fi Direct did not report the head-unit advertised device name",
                )
                return
            }
        } else {
            null
        }
        try {
            val nextSession = sessionFactory.create(
                appContext,
                transport,
                null,
                listenerFor(attemptGeneration),
            )
            if (closed.get() || generation != attemptGeneration) {
                nextSession.close()
                return
            }
            session = nextSession
            onProjectionView(nextSession.projectionView)
            nextSession.start()
            updateStatus(CarLifeStatus.WaitingForWirelessPhone)
            scheduleTimeout(WIRELESS_DISCOVERY_TIMEOUT_MILLIS)
            if (transport == CarLifeTransport.WIFI_DIRECT) {
                worker.execute {
                    runBootstrap(
                        attemptGeneration,
                        requireNotNull(wifiDirectDeviceName),
                        nextSession,
                    )
                }
            }
        } catch (error: CarLifeConnectionException) {
            fail(error.failureKind, error.message)
        } catch (error: Throwable) {
            fail(
                CarLifeFailureKind.PROTOCOL_INITIALIZATION,
                "Wireless CarLife protocol initialization failed: " +
                    error.javaClass.simpleName,
            )
        }
    }

    private fun runBootstrap(
        attemptGeneration: Int,
        peerDeviceName: String,
        session: CarLifeSession?,
    ) {
        var eofReconnects = 0
        while (!closed.get() && generation == attemptGeneration) {
            dispatch(attemptGeneration) {
                updateStatus(CarLifeStatus.WaitingForWirelessSpp)
                scheduleTimeout(WIRELESS_DISCOVERY_TIMEOUT_MILLIS)
            }
            val stream = try {
                sppFactory.connect(
                    appContext,
                    repairBluetoothAddress,
                )
            } catch (error: Throwable) {
                dispatch(attemptGeneration) {
                    fail(
                        sppConnectFailureKind(error),
                        error.message ?: error.javaClass.simpleName,
                    )
                }
                return
            }
            if (closed.get() || generation != attemptGeneration) {
                stream.close()
                return
            }
            sppStream = stream
            val reader = CarLifeWirelessFrameReader(stream)
            var reconnect = false
            var sppConnectedReported = false
            try {
                while (!closed.get() && generation == attemptGeneration) {
                    val frame = try {
                        reader.read(SPP_READ_TIMEOUT_MILLIS)
                    } catch (_: SocketTimeoutException) {
                        val networkReady = if (sppValidationOnly) {
                            true
                        } else {
                            networkSession
                                ?.let { runCatching { it.isReady() }.getOrDefault(false) }
                                ?: false
                        }
                        if (!networkReady) {
                            throw SocketException(
                                "The head-unit Wi-Fi Direct group is no longer available",
                            )
                        }
                        continue
                    }
                    val knownService =
                        CarLifeWirelessBootstrapCodec.isKnownService(frame.serviceType)
                    when (frame.serviceType) {
                        CarLifeWirelessBootstrapCodec.COMMUNICATION_READY -> Unit
                        CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST ->
                            stream.send(CarLifeWirelessBootstrapCodec.infoResponse())
                        CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST -> {
                            stream.send(
                                CarLifeWirelessBootstrapCodec.targetResponse(peerDeviceName),
                            )
                            if (
                                sppValidationOnly ||
                                awaitWirelessPeer(attemptGeneration)
                            ) {
                                stream.send(CarLifeWirelessBootstrapCodec.ipRequest())
                            } else {
                                return
                            }
                        }
                        CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE -> {
                            if (!sppValidationOnly) {
                                val phoneIp = CarLifeWirelessBootstrapCodec
                                    .phoneIpv4OrNull(frame.payload)
                                if (phoneIp == null) {
                                    retryIpRequest(attemptGeneration, stream)
                                } else {
                                    requireNotNull(session).attachWireless(phoneIp)
                                }
                            }
                        }
                        CarLifeWirelessBootstrapCodec.WIRELESS_STATUS_RESPONSE -> {
                            lastWirelessStatus =
                                CarLifeWirelessBootstrapCodec.wirelessStatus(frame.payload)
                        }
                        CarLifeWirelessBootstrapCodec.WIRELESS_BLUETOOTH_AUDIO_ENABLE -> {
                            bluetoothAudioEnabled = true
                        }
                    }
                    if (!sppConnectedReported && knownService) {
                        sppConnectedReported = true
                        dispatch(attemptGeneration) {
                            updateStatus(CarLifeStatus.SppConnected)
                            if (!sppValidationOnly) {
                                scheduleTimeout(PROTOCOL_TIMEOUT_MILLIS)
                            }
                        }
                        if (sppValidationOnly) return
                    }
                }
            } catch (error: Throwable) {
                if (closed.get() || generation != attemptGeneration) return
                reconnect =
                    error is EOFException &&
                        !attached &&
                        eofReconnects++ < MAX_SPP_EOF_RECONNECTS
                if (!reconnect) {
                    dispatch(attemptGeneration) {
                        fail(
                            bootstrapFailureKind(error),
                            error.message ?: error.javaClass.simpleName,
                        )
                    }
                }
            } finally {
                if (sppStream === stream) sppStream = null
                runCatching { stream.close() }
            }
            if (!reconnect) return
            try {
                Thread.sleep(SPP_RECONNECT_DELAY_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun awaitWirelessPeer(attemptGeneration: Int): Boolean {
        val network = requireNotNull(networkSession) {
            "Wi-Fi Direct network session is unavailable"
        }
        while (!closed.get() && generation == attemptGeneration) {
            if (!runCatching { network.isReady() }.getOrDefault(false)) {
                throw SocketException("The head-unit Wi-Fi Direct group is no longer available")
            }
            if (runCatching { network.isPeerConnected() }.getOrDefault(false)) {
                return true
            }
            try {
                Thread.sleep(P2P_PEER_POLL_INTERVAL_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    private fun retryIpRequest(
        attemptGeneration: Int,
        stream: BlockingDuplexByteStream,
    ) {
        val peerConnected = networkSession
            ?.let { runCatching { it.isPeerConnected() }.getOrDefault(false) }
            ?: false
        if (!peerConnected) return
        try {
            Thread.sleep(IP_REQUEST_RETRY_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return
        }
        if (closed.get() || generation != attemptGeneration) return
        stream.send(CarLifeWirelessBootstrapCodec.ipRequest())
    }

    private fun resetWirelessControlState() {
        lastWirelessStatus = null
        bluetoothAudioEnabled = false
    }

    private fun listenerFor(attemptGeneration: Int): CarLifeSessionListener =
        object : CarLifeSessionListener {
            override fun onAttached() = dispatch(attemptGeneration) {
                attached = true
                updateStatus(CarLifeStatus.NegotiatingProtocol(0))
                scheduleTimeout(PROTOCOL_TIMEOUT_MILLIS)
            }

            override fun onProgress(progressPercent: Int) = dispatch(attemptGeneration) {
                if (progressPercent >= 30) {
                    updateStatus(CarLifeStatus.Authenticating)
                    scheduleTimeout(PROTOCOL_TIMEOUT_MILLIS)
                } else {
                    updateStatus(
                        CarLifeStatus.NegotiatingProtocol(
                            progressPercent.coerceIn(0, 100),
                        ),
                    )
                }
            }

            override fun onEstablished() = dispatch(attemptGeneration) {
                attached = true
                established = true
                updateStatus(CarLifeStatus.PreparingDisplay)
                scheduleTimeout(MEDIA_TIMEOUT_MILLIS)
            }

            override fun onFirstVideoPacket() = dispatch(attemptGeneration) {
                attached = true
                established = true
                running = true
                clearTimeout()
                updateStatus(CarLifeStatus.Running)
            }

            override fun onDetached() = dispatch(attemptGeneration) {
                if (status is CarLifeStatus.Failed) return@dispatch
                val failure = when {
                    established -> CarLifeFailureKind.HEARTBEAT_TIMEOUT
                    attached -> CarLifeFailureKind.PROTOCOL_TIMEOUT
                    else -> CarLifeFailureKind.NETWORK_DISCONNECTED
                }
                fail(failure, "Wireless CarLife protocol transport detached")
            }

            override fun onAuthenticationFailed() = dispatch(attemptGeneration) {
                fail(
                    CarLifeFailureKind.AUTHENTICATION_FAILED,
                    "CarLife phone authentication was rejected",
                )
            }

            override fun onVersionUnsupported() = dispatch(attemptGeneration) {
                fail(
                    CarLifeFailureKind.VERSION_UNSUPPORTED,
                    "CarLife protocol version 4 was not accepted",
                )
            }

            override fun onRuntimeFailure(error: Throwable) = dispatch(attemptGeneration) {
                fail(runtimeFailureKind(error), error.message ?: error.javaClass.simpleName)
            }
        }

    private fun runtimeFailureKind(error: Throwable): CarLifeFailureKind {
        if (error is CarLifeConnectionException) return error.failureKind
        val message = error.message.orEmpty()
        return when {
            error is SocketException ||
                message.contains("socket", ignoreCase = true) ->
                if (attached) {
                    CarLifeFailureKind.NETWORK_DISCONNECTED
                } else {
                    CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT
                }
            message.contains("MediaCodec", ignoreCase = true) ||
                message.contains("AudioTrack", ignoreCase = true) ||
                message.contains("decoder", ignoreCase = true) ->
                CarLifeFailureKind.MEDIA_START_FAILED
            else -> CarLifeFailureKind.INTERNAL
        }
    }

    private fun bootstrapFailureKind(error: Throwable): CarLifeFailureKind =
        when {
            attached -> CarLifeFailureKind.NETWORK_DISCONNECTED
            error is SocketException -> CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT
            error is WirelessBluetoothException &&
                error.backend == WirelessBluetoothBackendType.ANDROID_RFCOMM ->
                CarLifeFailureKind.BLUETOOTH_SPP_UNAVAILABLE
            error is IOException -> CarLifeFailureKind.GOC_SPP_UNAVAILABLE
            else -> runtimeFailureKind(error)
        }

    private fun sppConnectFailureKind(error: Throwable): CarLifeFailureKind =
        when {
            error is CarLifeSppPreconditionException ->
                CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED
            error is WirelessBluetoothException &&
                error.backend == WirelessBluetoothBackendType.ANDROID_RFCOMM &&
                error.kind ==
                com.shilapi.xcertplay.network.WirelessBluetoothFailureKind.TRANSPORT_CONNECT ->
                CarLifeFailureKind.BLUETOOTH_SPP_UNAVAILABLE
            error is WirelessBluetoothException ->
                CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED
            else -> CarLifeFailureKind.GOC_SPP_UNAVAILABLE
        }

    private fun fail(kind: CarLifeFailureKind, detail: String?) {
        if (closed.get()) return
        generation++
        clearTimeout()
        mainHandler.removeCallbacks(networkCheck)
        unregisterNetworkReceiver()
        running = false
        updateStatus(CarLifeStatus.Failed(CarLifeFailure(kind, detail)))
        closeSpp()
        closeSession()
        releaseNetwork()
    }

    private fun updateStatus(next: CarLifeStatus) {
        status = next
        reportStatus(next)
    }

    private fun scheduleTimeout(delayMillis: Long) {
        clearTimeout()
        mainHandler.postDelayed(attemptTimeout, delayMillis)
    }

    private fun clearTimeout() {
        mainHandler.removeCallbacks(attemptTimeout)
    }

    private fun scheduleNetworkCheck(delayMillis: Long) {
        mainHandler.removeCallbacks(networkCheck)
        mainHandler.postDelayed(networkCheck, delayMillis)
    }

    private fun dispatch(attemptGeneration: Int, action: () -> Unit) {
        mainHandler.post {
            if (!closed.get() && generation == attemptGeneration) action()
        }
    }

    private fun closeSpp() {
        val owned = sppStream ?: return
        sppStream = null
        runCatching { owned.close() }
    }

    private fun closeSession() {
        onProjectionView(null)
        runCatching { session?.close() }
        session = null
    }

    private fun releaseNetwork() {
        val owned = networkSession ?: return
        networkSession = null
        runCatching {
            worker.execute {
                runCatching { owned.close() }
            }
        }
    }

    private fun registerNetworkReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(ACTION_WIFI_AP_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            appContext,
            networkReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterNetworkReceiver() {
        if (!receiverRegistered) return
        runCatching { appContext.unregisterReceiver(networkReceiver) }
        receiverRegistered = false
    }

    companion object {
        internal const val NETWORK_TIMEOUT_MILLIS = 15_000L
        internal const val WIRELESS_DISCOVERY_TIMEOUT_MILLIS = 120_000L
        internal const val PROTOCOL_TIMEOUT_MILLIS = 20_000L
        internal const val MEDIA_TIMEOUT_MILLIS = 15_000L
        private const val NETWORK_SETTLE_MILLIS = 1_000L
        private const val NETWORK_MONITOR_INTERVAL_MILLIS = 2_000L
        private const val SPP_READ_TIMEOUT_MILLIS = 2_000L
        private const val SPP_RECONNECT_DELAY_MILLIS = 2_000L
        private const val P2P_PEER_POLL_INTERVAL_MILLIS = 200L
        private const val IP_REQUEST_RETRY_MILLIS = 1_000L
        private const val MAX_SPP_EOF_RECONNECTS = 2
        private const val VALIDATION_DEVICE_NAME = "GeekPlay"
        private const val ACTION_WIFI_AP_STATE_CHANGED =
            "android.net.wifi.WIFI_AP_STATE_CHANGED"

        private fun defaultNetworkFactory(
            transport: CarLifeTransport,
        ): CarLifeWirelessNetworkSessionFactory = when (transport) {
            CarLifeTransport.WIFI_HOTSPOT -> HotspotCarLifeNetworkSessionFactory
            CarLifeTransport.WIFI_DIRECT -> WifiDirectCarLifeNetworkSessionFactory
            CarLifeTransport.USB_AOA ->
                throw IllegalArgumentException("USB is not a wireless CarLife transport")
        }
    }
}
