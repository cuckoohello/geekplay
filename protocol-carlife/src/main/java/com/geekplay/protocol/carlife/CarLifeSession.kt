package com.geekplay.protocol.carlife

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.StandardAndroidNavigationAudioAdapter
import com.geekplay.media.MainMediaAudioBuffer
import com.geekplay.media.TouchDispatchMetrics
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.transport.BlockingDuplexByteStream
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.location.VehicleLocationSource
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import java.io.Closeable
import java.io.EOFException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

sealed interface CarLifeStatus {
    data object PreparingWirelessNetwork : CarLifeStatus
    data class WirelessNetworkReady(
        val ssid: String,
        val passphrase: String,
        val band: String,
        val channel: Int,
    ) : CarLifeStatus
    data object WaitingForWirelessPhone : CarLifeStatus
    data object ConnectingWirelessChannels : CarLifeStatus
    data object StartingProtocol : CarLifeStatus
    data class Negotiating(val progressPercent: Int) : CarLifeStatus
    data object Authenticating : CarLifeStatus
    data object PreparingDisplay : CarLifeStatus
    data class VideoConfigured(
        val width: Int,
        val height: Int,
    ) : CarLifeStatus
    data object Running : CarLifeStatus
    data class Failed(val error: CarLifeFailure) : CarLifeStatus
}

interface CarLifeSessionObserver {
    fun onSessionActive() {}
    fun onSessionEnded() {}
    fun onHostUiRequested() {}
    fun onTransportError(error: CarLifeFailure) {}
    fun onDebugLog(message: String) {}
    fun onStatus(status: CarLifeStatus) {}
    fun onScreenStreamChanged(active: Boolean) {}
}

interface CarLifePresentation : Closeable {
    fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?)
    fun replaceSurface(surface: Surface?)
    fun detachSurface(surface: Surface)
    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean

    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        pointerX: Float?,
        pointerY: Float?,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = sendTouch(action, viewX, viewY, viewWidth, viewHeight)
}

data class CarLifeCloseResult(
    val completed: Boolean,
    val exceededWarningTimeout: Boolean,
    val networkRestoreFailure: CarLifeConnectionException? = null,
)

interface CarLifeSession : VehicleInputSink {
    val connectionMethod: ConnectionMethodKey
    val displaySize: DisplaySize
    fun mediaEvidence(): com.geekplay.media.ProjectionMediaEvidence? = null
    fun networkEvidence(): com.geekplay.platform.android.network.ProjectionNetworkEvidence? = null

    fun start()
    fun observeUsbDisconnect(observer: () -> Unit) = Unit
    fun updateAppearance(appearance: HostAppearance)
    fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean = false
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = false
    fun attachPresentation(observer: CarLifeSessionObserver): CarLifePresentation
    fun closeAndAwait(warningTimeoutMillis: Long): CarLifeCloseResult
}

enum class CarLifeTransportMode {
    USB,
    WIFI_HOTSPOT,
    WIFI_DIRECT,
}

fun ConnectionMethodKey.carLifeTransportMode(): CarLifeTransportMode =
    when (this) {
        CarLifeConnectionMethods.USB -> CarLifeTransportMode.USB
        CarLifeConnectionMethods.HOTSPOT -> CarLifeTransportMode.WIFI_HOTSPOT
        CarLifeConnectionMethods.WIFI_DIRECT -> CarLifeTransportMode.WIFI_DIRECT
        else -> throw IllegalArgumentException(
            "Unsupported CarLife connection method: ${method.value}",
        )
    }

interface CarLifeWirelessEndpointProvider : Closeable {
    val networkRestoreFailure: CarLifeConnectionException? get() = null
    val connectedBluetoothDevice: com.geekplay.network.WirelessBluetoothDevice? get() = null
    fun networkEvidence(): com.geekplay.platform.android.network.ProjectionNetworkEvidence? = null
    fun awaitPhoneAddress(onStatus: (CarLifeStatus) -> Unit): String
    fun completeBluetoothHandoff(
        isCancelled: () -> Boolean,
    ): WirelessBluetoothHandoffResult = WirelessBluetoothHandoffResult.NotRequired
}

data class CarLifeLaunchRequest(
    val usbDevice: UsbDevice? = null,
    val connectionMethod: ConnectionMethodKey,
    val displaySize: DisplaySize,
    val microphoneEnabled: Boolean = true,
    val microphoneGainPercent: Int = com.geekplay.configuration.ProjectionAudioSettings.DEFAULT_MICROPHONE_GAIN_PERCENT,
    val navigationAudioPolicy: NavigationAudioPolicy = NavigationAudioPolicy.MIX,
    val audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    val carBluetoothAudioEnabled: Boolean = false,
    val mainMediaAudioBufferDurationMs: Int = MainMediaAudioBuffer.DEFAULT_DURATION_MS,
    val targetVideoFrameRate: Int = ProjectionPerformanceSettings.DEFAULT_TARGET_VIDEO_FRAME_RATE,
    val locationReportingEnabled: Boolean = false,
    val locationSource: VehicleLocationSource? = null,
    val appearance: HostAppearance = HostAppearance.AUTO,
    val wirelessEndpointProvider: CarLifeWirelessEndpointProvider? = null,
    val hudEnabled: Boolean = true,
    val trace: (String) -> Unit = {},
) {
    val transportMode: CarLifeTransportMode = connectionMethod.carLifeTransportMode()

    init {
        require(transportMode != CarLifeTransportMode.USB || usbDevice != null) {
            "A USB CarLife request requires a UsbDevice"
        }
        require(
            transportMode == CarLifeTransportMode.USB ||
                wirelessEndpointProvider != null,
        ) {
            "A wireless CarLife request requires an endpoint provider"
        }
        require(
            transportMode != CarLifeTransportMode.USB ||
                wirelessEndpointProvider == null,
        ) {
            "A USB CarLife request cannot own a wireless endpoint provider"
        }
    }
}

object CarLifeSessionFactory {
    fun create(
        context: Context,
        request: CarLifeLaunchRequest,
        beforeConnect: () -> Unit = {},
        navigationAudioAdapter: NavigationAudioAdapter =
            StandardAndroidNavigationAudioAdapter,
        navigationGuidanceSink: NavigationGuidanceSink? = null,
        locationReportingObserver: (() -> com.geekplay.vehicle.location.LocationReportingObserver)? = null,
        onWirelessSessionEstablished: (String, String?) -> Unit = { _, _ -> },
    ): CarLifeSession {
        val appContext = context.applicationContext
        val navigationAudioOutputPlan =
            navigationAudioAdapter.prepareOutput(request.navigationAudioPolicy)
        val usbManager =
            appContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val openWirelessTransport = request.wirelessEndpointProvider?.let { endpointProvider ->
            { reportStatus: (CarLifeStatus) -> Unit ->
                try {
                    beforeConnect()
                    val phoneAddress = endpointProvider.awaitPhoneAddress(reportStatus)
                    reportStatus(CarLifeStatus.ConnectingWirelessChannels)
                    val transport = CarLifeWifiFrameTransport.connect(
                        phoneAddress,
                        diagnostics = request.trace,
                    )
                    OwnedCarLifeFrameTransport(transport, endpointProvider)
                } catch (error: Throwable) {
                    runCatching { endpointProvider.close() }.exceptionOrNull()
                        ?.let(error::addSuppressed)
                    throw error
                }
            }
        }
        return DefaultCarLifeSession(
            context = appContext,
            request = request,
            onWirelessSessionEstablished = {
                request.wirelessEndpointProvider?.connectedBluetoothDevice?.let { device ->
                    onWirelessSessionEstablished(device.address, device.name)
                }
            },
            navigationAudioAdapter = navigationAudioAdapter,
            handshake = CarLifeHandshake(CarLifeHandshakeConfigCompiler.compile(request)),
            traceSink = request.trace,
            watchUsbDevice = request.usbDevice?.let { device ->
                { onDetach -> watchCarLifeUsbDevice(appContext, device.deviceName, onDetach) }
            },
            openStream = { device ->
                beforeConnect()
                AndroidCarLifeUsbStreamFactory.open(usbManager, device)
            },
            openTransport = openWirelessTransport,
            createMedia = { sender, videoInfo ->
                AndroidCarLifeSessionMedia(
                    context = appContext,
                    initialVideoInfo = videoInfo,
                    sender = sender,
                    microphoneEnabled = request.microphoneEnabled,
                    microphoneGainPercent = request.microphoneGainPercent,
                    mainMediaAudioBufferDurationMs =
                        request.mainMediaAudioBufferDurationMs,
                    navigationAudioOutputPlan = navigationAudioOutputPlan,
                    audioOutputs = request.audioOutputs,
                    carBluetoothAudioEnabled = request.carBluetoothAudioEnabled,
                    diagnostics = request.trace,
                )
            },
            navigationGuidanceSink = navigationGuidanceSink.takeIf { request.hudEnabled },
            gpsPublisherFactory = { sender ->
                if (request.locationReportingEnabled) {
                    request.locationSource?.let { source ->
                        DefaultCarLifeGpsPublisher(source, sender, locationReportingObserver?.invoke())
                    } ?: NoOpCarLifeGpsPublisher
                } else {
                    NoOpCarLifeGpsPublisher
                }
            },
            themePublisherFactory = { sender ->
                AndroidCarLifeThemePublisher(appContext, sender, request.appearance)
            },
        )
    }
}

private fun watchCarLifeUsbDevice(context: Context, deviceName: String, onDetach: () -> Unit): Closeable {
    val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
            if (intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)?.deviceName == deviceName) {
                onDetach()
            }
        }
    }
    ContextCompat.registerReceiver(
        context, receiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    return Closeable { context.unregisterReceiver(receiver) }
}

internal object CarLifeHandshakeConfigCompiler {
    fun compile(request: CarLifeLaunchRequest): CarLifeHandshakeConfig {
        val videoSize = fitVideoSize(request.displaySize)
        val supportedAbis = Build.SUPPORTED_ABIS.orEmpty()
        return CarLifeHandshakeConfig(
            deviceInfo = CarLifeDeviceInfo(
                os = "Android",
                board = Build.BOARD,
                bootloader = Build.BOOTLOADER,
                brand = Build.BRAND,
                cpuAbi = supportedAbis.getOrNull(0),
                cpuAbi2 = supportedAbis.getOrNull(1),
                device = Build.DEVICE,
                display = Build.DISPLAY,
                fingerprint = Build.FINGERPRINT,
                hardware = Build.HARDWARE,
                host = Build.HOST,
                cid = Build.ID,
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                product = Build.PRODUCT,
                serial = "unknown",
                codename = Build.VERSION.CODENAME,
                incremental = Build.VERSION.INCREMENTAL,
                release = Build.VERSION.RELEASE,
                sdk = Build.VERSION.SDK_INT.toString(),
                sdkInt = Build.VERSION.SDK_INT,
                carlifeVersion = CARLIFE_SDK_VERSION_NAME,
            ),
            videoEncoderInfo = CarLifeVideoEncoderInfo(
                width = videoSize.widthPixels,
                height = videoSize.heightPixels,
                frameRate = request.targetVideoFrameRate,
            ),
            featureConfig = CarLifeFeatureConfigList(
                features = listOf(
                    CarLifeFeatureConfig(
                        "CONNECT_TYPE",
                        when (request.transportMode) {
                            CarLifeTransportMode.USB -> CONNECT_TYPE_USB
                            CarLifeTransportMode.WIFI_HOTSPOT ->
                                CONNECT_TYPE_WIFI_HOTSPOT
                            CarLifeTransportMode.WIFI_DIRECT ->
                                CONNECT_TYPE_WIFI_DIRECT
                        },
                    ),
                    CarLifeFeatureConfig(
                        "AUDIO_TRANSMISSION_MODE",
                        if (request.carBluetoothAudioEnabled) {
                            AUDIO_TRANSMISSION_BLUETOOTH
                        } else {
                            AUDIO_TRANSMISSION_PROJECTION
                        },
                    ),
                ),
                huBtAudioSupport = request.carBluetoothAudioEnabled,
            ),
            vehicleInfo = CarLifeVehicleInfoList(
                if (request.locationReportingEnabled && request.locationSource != null) {
                    listOf(
                        CarLifeVehicleInfo(
                            moduleId = CarLifeVehicleModule.GPS,
                            supportFlag = VEHICLE_INFO_SUPPORTED,
                        ),
                    )
                } else {
                    emptyList()
                },
            ),
        )
    }

    private fun fitVideoSize(displaySize: DisplaySize): DisplaySize {
        val scale = min(
            1.0,
            min(
                MAX_VIDEO_WIDTH.toDouble() / displaySize.widthPixels,
                MAX_VIDEO_HEIGHT.toDouble() / displaySize.heightPixels,
            ),
        )
        val width = ((displaySize.widthPixels * scale).toInt() and -2).coerceAtLeast(2)
        val height = ((displaySize.heightPixels * scale).toInt() and -2).coerceAtLeast(2)
        return DisplaySize(width, height)
    }

    private const val CARLIFE_SDK_VERSION_NAME = "4.0.0"
    private const val CONNECT_TYPE_USB = 2
    private const val CONNECT_TYPE_WIFI_HOTSPOT = 5
    private const val CONNECT_TYPE_WIFI_DIRECT = 9
    private const val AUDIO_TRANSMISSION_PROJECTION = 0
    private const val AUDIO_TRANSMISSION_BLUETOOTH = 1
    private const val VEHICLE_INFO_SUPPORTED = 1
    private const val MAX_VIDEO_WIDTH = 1920
    private const val MAX_VIDEO_HEIGHT = 1080
}

internal interface CarLifeSessionMedia : Closeable {
    fun mediaEvidence(): com.geekplay.media.ProjectionMediaEvidence? = null
    fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?)
    fun updateNavigationAudioOutputPlan(plan: com.geekplay.platform.android.audio.NavigationAudioOutputPlan): Boolean = false
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = false
    fun accept(frame: CarLifeFrame)
    fun onVideoInitialized(videoInfo: CarLifeVideoEncoderInfo)
    fun onVideoBacklogDropped(): Boolean = false
    fun attachSurface(surface: Surface)
    fun detachSurface(surface: Surface)
    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean

    fun sendTouch(
        action: Int,
        viewX: Float,
        viewY: Float,
        pointerX: Float?,
        pointerY: Float?,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = sendTouch(action, viewX, viewY, viewWidth, viewHeight)

    fun sendHardKey(keyCode: Int): Boolean
}

internal interface CarLifePresentationDispatcher : Closeable {
    fun dispatch(command: () -> Unit): Boolean
}

internal enum class CarLifeRuntimeThread(
    val threadName: String,
) {
    SESSION("carlife-session"),
    PRESENTATION("carlife-presentation"),
    HEARTBEAT("carlife-heartbeat"),
    BLUETOOTH_HANDOFF("carlife-bluetooth-handoff"),
}

internal fun carLifeRuntimeThreadPriority(role: CarLifeRuntimeThread): Int = when (role) {
    CarLifeRuntimeThread.SESSION,
    CarLifeRuntimeThread.PRESENTATION,
    CarLifeRuntimeThread.BLUETOOTH_HANDOFF,
    -> Process.THREAD_PRIORITY_DISPLAY
    CarLifeRuntimeThread.HEARTBEAT -> Process.THREAD_PRIORITY_DEFAULT
}

private fun carLifeRuntimeThread(
    role: CarLifeRuntimeThread,
    task: Runnable,
): Thread = Thread(
    {
        runCatching {
            Process.setThreadPriority(carLifeRuntimeThreadPriority(role))
        }
        task.run()
    },
    role.threadName,
).apply { isDaemon = true }

private class ExecutorCarLifePresentationDispatcher : CarLifePresentationDispatcher {
    private val closed = AtomicBoolean(false)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        carLifeRuntimeThread(CarLifeRuntimeThread.PRESENTATION, task)
    }

    override fun dispatch(command: () -> Unit): Boolean {
        if (closed.get()) return false
        return runCatching {
            executor.execute(command)
            true
        }.getOrDefault(false)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) executor.shutdownNow()
    }
}

internal class DefaultCarLifeSession(
    private val context: Context,
    private val request: CarLifeLaunchRequest,
    private val onWirelessSessionEstablished: () -> Unit = {},
    private val navigationAudioAdapter: NavigationAudioAdapter = StandardAndroidNavigationAudioAdapter,
    private val handshake: CarLifeHandshake,
    private val openStream: (UsbDevice) -> BlockingDuplexByteStream,
    private val openTransport:
        (((CarLifeStatus) -> Unit) -> CarLifeFrameTransport)? = null,
    createMedia: (CarLifeFrameSender, CarLifeVideoEncoderInfo) -> CarLifeSessionMedia,
    navigationGuidanceSink: NavigationGuidanceSink? = null,
    gpsPublisherFactory: (CarLifeFrameSender) -> CarLifeGpsPublisher = {
        NoOpCarLifeGpsPublisher
    },
    themePublisherFactory: (CarLifeFrameSender) -> CarLifeThemePublisher = {
        NoOpCarLifeThemePublisher
    },
    private val protocolTimeoutMillis: Long = PROTOCOL_TIMEOUT_MILLIS,
    private val mediaStartTimeoutMillis: Long = MEDIA_START_TIMEOUT_MILLIS,
    private val frameReadTimeoutMillis: Long = FRAME_READ_TIMEOUT_MILLIS,
    private val nanoTime: () -> Long = System::nanoTime,
    private val presentationDispatcher: CarLifePresentationDispatcher =
        ExecutorCarLifePresentationDispatcher(),
    private val watchUsbDevice: ((onDetach: () -> Unit) -> Closeable)? = null,
    private val traceSink: (String) -> Unit = {},
) : CarLifeSession {
    private val operationLock = Any()
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val closeRequested = AtomicBoolean(false)
    private val cleanupStarted = AtomicBoolean(false)
    private val failureReported = AtomicBoolean(false)
    private val runtimeDone = CountDownLatch(1)
    private val worker = Executors.newSingleThreadExecutor { task ->
        carLifeRuntimeThread(CarLifeRuntimeThread.SESSION, task)
    }
    private val heartbeatWorker = Executors.newSingleThreadScheduledExecutor { task ->
        carLifeRuntimeThread(CarLifeRuntimeThread.HEARTBEAT, task)
    }
    private val bluetoothHandoffWorker = Executors.newSingleThreadExecutor { task ->
        carLifeRuntimeThread(CarLifeRuntimeThread.BLUETOOTH_HANDOFF, task)
    }
    private val bluetoothHandoffStarted = AtomicBoolean(false)
    private val heartbeatStarted = AtomicBoolean(false)
    private val touchDispatchLock = Any()
    private val touchMetrics = TouchDispatchMetrics()
    private var pendingTouchMove: TouchCommand? = null
    private var touchMoveDrainScheduled = false
    private var touchMoveDrainGeneration = 0L
    private val media = createMedia(
        CarLifeFrameSender(::sendProjectionFrame),
        handshake.videoEncoderInfo,
    )
    override fun mediaEvidence() = media.mediaEvidence()
    override fun networkEvidence() = request.wirelessEndpointProvider?.networkEvidence()
    private val gpsPublisher = gpsPublisherFactory(CarLifeFrameSender(::sendProjectionFrame))
    private val themePublisher = themePublisherFactory(CarLifeFrameSender(::sendProjectionFrame))
    private val navigationGuidance = navigationGuidanceSink?.let {
        CarLifeNavigationGuidanceController(
            sender = CarLifeFrameSender(::sendProjectionFrame),
            sink = it,
            nanoTime = nanoTime,
        )
    }
    private val mediaState = CarLifeMediaState()
    private val vehicleInput = CarLifeVehicleInputMapper({ mediaState.playing }, ::sendHardKey)
    private val frameWriter = CarLifeFrameWriter(
        resolve = resolve@{ frame ->
            transport?.pendingWrite(frame)
        },
        onFailure = ::onFrameWriteFailure,
        threadName = "carlife-send",
    )

    @Volatile
    private var transport: CarLifeFrameTransport? = null

    private var activePresentation: DefaultCarLifePresentation? = null
    private var usbObservation: Closeable? = null
    @Volatile private var onUsbDisconnect: () -> Unit = {}
    private var lastStatus: CarLifeStatus? = null
    private var sessionActive = false
    private var sessionEnded = false
    private var screenStreamActive = false
    private var protocolDeadlineNanos = 0L
    private var mediaStartDeadlineNanos = 0L
    private var lastRxFrame: CarLifeFrame? = null
    private var lastTxFrame: CarLifeFrame? = null
    private var lastRxAtNanos = 0L
    private var lastTxAtNanos = 0L
    private var rxFrameCount = 0
    private var txFrameCount = 0
    private var unknownRxCount = 0
    private var decodeErrorCount = 0
    private var tracedState = CarLifeHandshakeState.NEW

    override val connectionMethod: ConnectionMethodKey
        get() = request.connectionMethod

    override val displaySize: DisplaySize
        get() = request.displaySize

    override fun updateAppearance(appearance: HostAppearance) {
        themePublisher.updateAppearance(appearance)
    }

    override fun updateNavigationAudioPolicy(policy: NavigationAudioPolicy): Boolean = synchronized(operationLock) {
        if (closeRequested.get() || !synchronized(stateLock) { sessionActive }) return@synchronized false
        media.updateNavigationAudioOutputPlan(navigationAudioAdapter.apply(policy))
    }

    override fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings): Boolean = synchronized(operationLock) {
        if (closeRequested.get() || !synchronized(stateLock) { sessionActive }) return@synchronized false
        media.updateAudioOutputs(settings)
    }

    override fun observeUsbDisconnect(observer: () -> Unit) {
        onUsbDisconnect = observer
    }

    override fun start() {
        check(!closeRequested.get()) { "CarLife Session is closed" }
        if (!started.compareAndSet(false, true)) return
        reportStatus(CarLifeStatus.StartingProtocol)
        try {
            synchronized(operationLock) {
                usbObservation = watchUsbDevice?.invoke { onUsbDisconnect() }
            }
            worker.execute(::runSession)
        } catch (error: Throwable) {
            reportFailure(error)
            finishRuntime()
            throw error
        }
    }

    override fun submit(input: VehicleInput): Boolean =
        vehicleInput.submit(input)

    override fun attachPresentation(observer: CarLifeSessionObserver): CarLifePresentation =
        synchronized(operationLock) {
            check(!closeRequested.get()) { "CarLife Session is closed" }
            activePresentation?.retire()
            val presentation = DefaultCarLifePresentation(this, observer)
            val replay = synchronized(stateLock) {
                activePresentation = presentation
                ReplayState(
                    status = lastStatus,
                    sessionActive = sessionActive,
                    sessionEnded = sessionEnded,
                    screenStreamActive = screenStreamActive,
                )
            }
            presentation.replay(replay)
            presentation
        }

    override fun closeAndAwait(warningTimeoutMillis: Long): CarLifeCloseResult {
        require(warningTimeoutMillis >= 0) { "warningTimeoutMillis must not be negative" }
        synchronized(operationLock) {
            usbObservation?.close()
            usbObservation = null
        }
        requestClose()
        val completed = try {
            runtimeDone.await(warningTimeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        return CarLifeCloseResult(
            completed = completed,
            exceededWarningTimeout = !completed,
            networkRestoreFailure = request.wirelessEndpointProvider?.networkRestoreFailure.takeIf { completed },
        )
    }

    private fun runSession() {
        var terminalEventReported = false
        try {
            val activeTransport = openTransport?.invoke(::reportStatus)
                ?: CarLifeUsbFrameTransport(
                    openStream(requireNotNull(request.usbDevice)),
                )
            if (closeRequested.get()) {
                activeTransport.close()
                return
            }
            transport = activeTransport
            debug("${activeTransport.label} transport attached")
            trace("[MODE] transport=${request.transportMode} label=${activeTransport.label}")
            protocolDeadlineNanos = deadlineAfter(protocolTimeoutMillis)
            if (!applyOutput(activeTransport, handshake.start())) {
                terminalEventReported = true
                return
            }
            traceState()

            while (!closeRequested.get()) {
                timeoutFailure()?.let { failure ->
                    reportFailure(failure)
                    terminalEventReported = true
                    return
                }
                val rawFrame = try {
                    activeTransport.read(frameReadTimeoutMillis)
                } catch (_: SocketTimeoutException) {
                    if (activeTransport.consumeVideoBacklogDrop()) {
                        media.onVideoBacklogDropped()
                    }
                    timeoutFailure()?.let { failure ->
                        reportFailure(failure)
                        terminalEventReported = true
                        return
                    }
                    continue
                }
                lastRxFrame = rawFrame
                lastRxAtNanos = nanoTime()
                rxFrameCount += 1
                if (activeTransport.consumeVideoBacklogDrop()) {
                    media.onVideoBacklogDropped()
                }
                traceFrame("RX", rawFrame)
                if (CarLifeService.nameOf(rawFrame.serviceType).startsWith("UNKNOWN_")) {
                    unknownRxCount += 1
                    trace("[RX_UNKNOWN] 0x${rawFrame.serviceType.toString(16)} len=${rawFrame.payload.size} state=${handshake.state}")
                }
                val frame = rawFrame
                val output = try {
                    when {
                        frame.channel == CarLifeChannel.COMMAND -> handshake.accept(frame)
                        frame.channel == CarLifeChannel.VIDEO &&
                            handshake.state != CarLifeHandshakeState.STREAMING ->
                            handshake.accept(frame)
                        else -> CarLifeHandshakeOutput.EMPTY
                    }
                } catch (error: CarLifeConnectionException) {
                    decodeErrorCount += 1
                    trace(
                        "[DECODE_ERROR] 0x${rawFrame.serviceType.toString(16)} " +
                            "len=${rawFrame.payload.size} state=${handshake.state} " +
                            "error=${error.failureKind.code}: ${error.message}",
                    )
                    throw error
                } catch (error: CarLifeProtocolException) {
                    decodeErrorCount += 1
                    trace(
                        "[DECODE_ERROR] 0x${rawFrame.serviceType.toString(16)} " +
                            "len=${rawFrame.payload.size} state=${handshake.state} " +
                            "error=${error.message}",
                    )
                    throw error
                }
                traceState()
                if (frame.serviceType == CarLifeService.MOBILE_DEVICE_INFO) {
                    handshake.phoneSummary()?.let { trace("[PHONE] $it") }
                }
                if (!applyOutput(activeTransport, output)) {
                    terminalEventReported = true
                    return
                }
                if (handshake.established) {
                    try {
                        if (mediaState.accept(frame)) {
                            com.geekplay.media.ProjectionMediaSessionBridge.publish(this, mediaState.nowPlaying)
                        }
                    } catch (error: CarLifeProtocolException) {
                        debug("Invalid CarLife media metadata: ${error.message}")
                    }
                    navigationGuidance?.accept(frame)
                    media.accept(frame)
                }
            }
        } catch (error: Throwable) {
            if (!closeRequested.get() && !terminalEventReported) {
                reportFailure(error)
            }
        } finally {
            finishRuntime()
        }
    }

    private fun applyOutput(
        activeTransport: CarLifeFrameTransport,
        output: CarLifeHandshakeOutput,
    ): Boolean {
        output.frames.forEach { frame ->
            if (transport !== activeTransport || closeRequested.get()) return false
            lastTxFrame = frame
            lastTxAtNanos = nanoTime()
            txFrameCount += 1
            traceFrame("TX", frame)
            if (!frameWriter.sendAndAwait(frame, HANDSHAKE_WRITE_TIMEOUT_MILLIS)) {
                if (closeRequested.get()) return false
                trace("[TX_FAILED] 0x${frame.serviceType.toString(16)} state=${handshake.state}")
                throw CarLifeConnectionException(CarLifeFailureKind.PROTOCOL_TIMEOUT,
                    "Could not deliver CarLife handshake reply 0x${frame.serviceType.toString(16)}")
            }
        }
        output.events.forEach { event ->
            when (event) {
                is CarLifeHandshakeEvent.Progress -> {
                    if (event.percent == 70) trace("[AUTH] established")
                    reportStatus(
                        when {
                            event.percent >= 70 -> CarLifeStatus.PreparingDisplay
                            event.percent >= HEARTBEAT_START_PROGRESS ->
                                CarLifeStatus.Authenticating
                            else -> CarLifeStatus.Negotiating(event.percent)
                        },
                    )
                    if (event.percent >= HEARTBEAT_START_PROGRESS) {
                        startHeartbeat(activeTransport)
                    }
                }
                is CarLifeHandshakeEvent.VideoInitialized -> {
                    media.onVideoInitialized(event.videoInfo)
                    reportStatus(
                        CarLifeStatus.VideoConfigured(
                            width = event.videoInfo.width,
                            height = event.videoInfo.height,
                        ),
                    )
                }
                is CarLifeHandshakeEvent.GpsReportingChanged -> {
                    gpsPublisher.setReportingEnabled(event.enabled)
                    debug("GPS reporting ${if (event.enabled) "started" else "stopped"} by phone")
                }
                CarLifeHandshakeEvent.Established -> {
                    com.geekplay.media.ProjectionMediaSessionBridge.attach(context, this, ::sendMediaCommand)
                    com.geekplay.media.ProjectionMediaSessionBridge.setControlsAvailable(this, true)
                    themePublisher.onEstablished()
                    gpsPublisher.start()
                    navigationGuidance?.onEstablished()
                    mediaStartDeadlineNanos = deadlineAfter(mediaStartTimeoutMillis)
                    reportSessionActive()
                    reportStatus(CarLifeStatus.PreparingDisplay)
                    maybeCompleteBluetoothHandoff()
                }
                CarLifeHandshakeEvent.FirstVideoPacket -> {
                    mediaStartDeadlineNanos = 0L
                    reportScreenStream(active = true)
                    reportStatus(CarLifeStatus.Running)
                }
                CarLifeHandshakeEvent.HostUiRequested -> reportHostUiRequested()
                CarLifeHandshakeEvent.VersionUnsupported -> {
                    trace("[AUTH] version unsupported")
                    reportFailure(CarLifeFailureKind.VERSION_UNSUPPORTED)
                    return false
                }
                is CarLifeHandshakeEvent.AuthenticationFailed -> {
                    trace("[AUTH] rejected detail=${event.detail}")
                    reportFailure(CarLifeFailure(CarLifeFailureKind.AUTHENTICATION_FAILED, event.detail))
                    return false
                }
            }
        }
        return true
    }

    private fun timeoutFailure(): CarLifeFailure? {
        val nowNanos = nanoTime()
        val kind = when (handshake.state) {
            CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH,
            CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION ->
                if (protocolDeadlineNanos != 0L && nowNanos >= protocolDeadlineNanos) {
                    CarLifeFailureKind.PROTOCOL_TIMEOUT
                } else {
                    null
                }
            CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION,
            CarLifeHandshakeState.WAITING_FOR_VIDEO ->
                if (mediaStartDeadlineNanos != 0L && nowNanos >= mediaStartDeadlineNanos) {
                    CarLifeFailureKind.MEDIA_START_FAILED
                } else {
                    null
                }
            CarLifeHandshakeState.NEW,
            CarLifeHandshakeState.STREAMING,
            CarLifeHandshakeState.FAILED -> null
        }
        if (kind == null) return null
        val expectation = handshake.expectation()
        val expected = expectation.expectedServices
            .joinToString("|", transform = CarLifeService::nameOf)
            .ifBlank { "none" }
        val lastRx = lastRxFrame?.let {
            "${CarLifeService.nameOf(it.serviceType)}(${ageMillis(lastRxAtNanos)}ms)"
        } ?: "none"
        val lastTx = lastTxFrame?.let {
            "${CarLifeService.nameOf(it.serviceType)}(${ageMillis(lastTxAtNanos)}ms)"
        } ?: "none"
        val detail = "state=${handshake.state.name} expected=$expected " +
            "lastRx=$lastRx lastTx=$lastTx " +
            "rx=$rxFrameCount tx=$txFrameCount unknown=$unknownRxCount decodeErrors=$decodeErrorCount"
        trace("[TIMEOUT] $detail")
        val diagnosis = when {
            unknownRxCount > 0 ->
                "phone sent $unknownRxCount unrecognized service frame(s)"
            decodeErrorCount > 0 ->
                "phone sent $decodeErrorCount frame(s) that failed to decode"
            handshake.state == CarLifeHandshakeState.WAITING_FOR_VERSION_MATCH ->
                "phone did not send PROTOCOL_VERSION_MATCH_STATUS"
            handshake.state == CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION ->
                "phone did not send MOBILE_AUTHENTICATION_RESULT"
            handshake.state == CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION ->
                "phone did not send VIDEO_ENCODER_INIT_DONE"
            handshake.state == CarLifeHandshakeState.WAITING_FOR_VIDEO ->
                "phone did not send VIDEO_DATA"
            else -> "no expected frame arrived before the deadline"
        }
        trace("[DIAGNOSIS] $diagnosis")
        return CarLifeFailure(kind, detail)
    }

    private fun ageMillis(atNanos: Long): Long =
        if (atNanos == 0L) -1 else (nanoTime() - atNanos) / 1_000_000L

    private fun deadlineAfter(timeoutMillis: Long): Long =
        nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND

    private fun startHeartbeat(activeTransport: CarLifeFrameTransport) {
        if (closeRequested.get() || !heartbeatStarted.compareAndSet(false, true)) return
        heartbeatWorker.scheduleWithFixedDelay(
            heartbeat@{
                if (closeRequested.get() || transport !== activeTransport) return@heartbeat
                try {
                    val nowMillis = System.currentTimeMillis()
                    if (!sendFrame(
                        handshake.heartbeat((nowMillis and 0x7fff_ffffL).toInt()),
                    )) {
                        throw java.io.IOException("Could not queue CarLife heartbeat")
                    }
                } catch (error: Throwable) {
                    if (!closeRequested.get()) {
                        reportFailure(error)
                        requestClose()
                    }
                }
            },
            HEARTBEAT_INITIAL_DELAY_MILLIS,
            HEARTBEAT_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun sendProjectionFrame(frame: CarLifeFrame): Boolean = isProtocolActive() && sendFrame(frame)

    private fun sendFrame(frame: CarLifeFrame): Boolean = frameWriter.send(frame)

    private fun requestClose() {
        if (!closeRequested.compareAndSet(false, true)) return
        synchronized(operationLock) {
            activePresentation?.retire()
        }
        synchronized(touchDispatchLock) {
            touchMoveDrainGeneration++
            touchMoveDrainScheduled = false
            pendingTouchMove = null
        }
        presentationDispatcher.close()
        heartbeatWorker.shutdownNow()
        frameWriter.close()
        transport?.let { runCatching { it.close() } }
        request.wirelessEndpointProvider?.let { runCatching { it.close() } }
        if (!started.get()) {
            finishRuntime()
        } else {
            worker.shutdownNow()
        }
    }

    private fun maybeCompleteBluetoothHandoff() {
        if (request.carBluetoothAudioEnabled) {
            debug("CarLife audio uses vehicle Bluetooth; keeping Bluetooth profiles")
            return
        }
        val endpointProvider = request.wirelessEndpointProvider ?: return
        if (!bluetoothHandoffStarted.compareAndSet(false, true)) return
        bluetoothHandoffWorker.execute {
            val result = try {
                endpointProvider.completeBluetoothHandoff { closeRequested.get() }
            } catch (error: Throwable) {
                WirelessBluetoothHandoffResult.Skipped(
                    error.message ?: error.javaClass.simpleName,
                )
            }
            val detail = when (result) {
                WirelessBluetoothHandoffResult.NotRequired -> "not_required"
                is WirelessBluetoothHandoffResult.Completed -> "completed ${result.detail}"
                is WirelessBluetoothHandoffResult.Skipped -> "skipped ${result.reason}"
            }
            debug("CarLife head-unit audio Bluetooth handoff $detail")
        }
    }

    private fun finishRuntime() {
        if (!cleanupStarted.compareAndSet(false, true)) return
        com.geekplay.media.ProjectionMediaSessionBridge.detach(context, this)
        closeRequested.set(true)
        heartbeatWorker.shutdownNow()
        bluetoothHandoffWorker.shutdownNow()
        frameWriter.close()
        val ownedTransport = transport
        transport = null
        runCatching { ownedTransport?.close() }
        handshake.close()
        request.wirelessEndpointProvider?.let { runCatching { it.close() } }
        presentationDispatcher.close()
        runCatching { themePublisher.close() }
        runCatching { gpsPublisher.close() }
        runCatching { navigationGuidance?.close() }
        runCatching { media.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife media", error) }
        worker.shutdown()
        reportScreenStream(active = false)
        reportSessionEnded()
        synchronized(operationLock) {
            activePresentation?.retire()
            synchronized(stateLock) {
                activePresentation = null
            }
        }
        runtimeDone.countDown()
    }

    private fun reportFailure(error: Throwable) {
        val failure = when (error) {
            is CarLifeConnectionException ->
                CarLifeFailure(
                    kind = error.failureKind,
                    detail = error.message,
                    wirelessBackend = error.wirelessBackend,
                    networkReason = (error.cause as? com.geekplay.platform.android.network.HeadUnitNetworkException)?.reason,
                )
            is EOFException ->
                CarLifeFailure(
                    if (request.transportMode == CarLifeTransportMode.USB) {
                        CarLifeFailureKind.DEVICE_DETACHED
                    } else {
                        CarLifeFailureKind.WIRELESS_CHANNEL_UNAVAILABLE
                    },
                    error.message,
                )
            is java.io.IOException ->
                CarLifeFailure(
                    if (request.transportMode == CarLifeTransportMode.USB) {
                        CarLifeFailureKind.INTERNAL
                    } else {
                        CarLifeFailureKind.WIRELESS_CHANNEL_UNAVAILABLE
                    },
                    error.message,
                )
            else ->
                CarLifeFailure(
                    CarLifeFailureKind.INTERNAL,
                    error.message ?: error::class.java.simpleName,
                )
        }
        reportFailure(failure)
    }

    private fun reportFailure(kind: CarLifeFailureKind) =
        reportFailure(CarLifeFailure(kind))

    private fun reportFailure(failure: CarLifeFailure) {
        if (!failureReported.compareAndSet(false, true)) return
        reportStatus(CarLifeStatus.Failed(failure))
        currentObserver()?.onTransportError(failure)
    }

    private fun onFrameWriteFailure(error: Throwable) {
        if (closeRequested.get()) return
        debug("Could not write CarLife frame: ${error.message}")
        reportFailure(error)
        requestClose()
    }

    private fun reportStatus(status: CarLifeStatus) {
        val observer = synchronized(stateLock) {
            lastStatus = status
            activePresentation?.observer
        }
        observer?.onStatus(status)
    }

    private fun reportSessionActive() {
        var rememberDevice = false
        val observer = synchronized(stateLock) {
            rememberDevice = !sessionActive && request.connectionMethod == CarLifeConnectionMethods.WIFI_DIRECT
            sessionActive = true
            activePresentation?.observer
        }
        if (rememberDevice) onWirelessSessionEstablished()
        observer?.onSessionActive()
    }

    private fun reportHostUiRequested() {
        val observer = synchronized(stateLock) {
            if (!sessionActive || sessionEnded) return
            activePresentation?.observer
        }
        debug("CarLife phone requested the head-unit home screen")
        observer?.onHostUiRequested()
    }

    private fun reportSessionEnded() {
        val observer = synchronized(stateLock) {
            if (sessionEnded) return
            sessionEnded = true
            activePresentation?.observer
        }
        observer?.onSessionEnded()
    }

    private fun reportScreenStream(active: Boolean) {
        val observer = synchronized(stateLock) {
            if (screenStreamActive == active) return
            screenStreamActive = active
            activePresentation?.observer
        }
        observer?.onScreenStreamChanged(active)
    }

    private fun debug(message: String) {
        Log.i(TAG, message)
        currentObserver()?.onDebugLog(message)
    }

    private fun traceFrame(direction: String, frame: CarLifeFrame) {
        // Video, media, touch and voice frames are hot-path traffic. Trace them only while the
        // handshake is still being diagnosed; after streaming starts, keep control frames only.
        if (frame.channel != CarLifeChannel.COMMAND &&
            handshake.state == CarLifeHandshakeState.STREAMING
        ) {
            return
        }
        trace(
            "[$direction] 0x${frame.serviceType.toString(16)} " +
                "${CarLifeService.nameOf(frame.serviceType)} " +
                "channel=${channelName(frame.channel)} len=${frame.payload.size} " +
                "state=${handshake.state}",
        )
    }

    private fun trace(message: String) {
        traceSink("[CL] $message")
    }

    private fun traceState() {
        if (handshake.state == tracedState) return
        trace("[STATE] ${tracedState.name} -> ${handshake.state.name}")
        tracedState = handshake.state
    }

    private fun channelName(channel: Int): String = when (channel) {
        CarLifeChannel.COMMAND -> "COMMAND"
        CarLifeChannel.VIDEO -> "VIDEO"
        CarLifeChannel.MEDIA -> "MEDIA"
        CarLifeChannel.TTS -> "TTS"
        CarLifeChannel.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
        CarLifeChannel.TOUCH -> "TOUCH"
        else -> "CHANNEL_$channel"
    }

    private fun currentObserver(): CarLifeSessionObserver? =
        synchronized(stateLock) { activePresentation?.observer }

    private fun replaceSurface(
        presentation: DefaultCarLifePresentation,
        surface: Surface?,
    ) {
        val previous = synchronized(operationLock) {
            if (closeRequested.get() || activePresentation !== presentation) return
            val current = presentation.surface
            if (current === surface) return
            presentation.surface = surface
            current
        }
        presentationDispatcher.dispatch {
            if (previous != null) media.detachSurface(previous)
            if (surface != null && isActive(presentation)) media.attachSurface(surface)
        }
    }

    private fun detachSurface(
        presentation: DefaultCarLifePresentation,
        surface: Surface,
    ) {
        val detached = synchronized(operationLock) {
            if (activePresentation !== presentation || presentation.surface !== surface) {
                false
            } else {
                presentation.surface = null
                true
            }
        }
        if (detached) presentationDispatcher.dispatch { media.detachSurface(surface) }
    }

    private fun closePresentation(presentation: DefaultCarLifePresentation) =
        synchronized(operationLock) {
            if (activePresentation !== presentation) {
                presentation.retire()
                return
            }
            presentation.retire()
            synchronized(stateLock) {
                if (activePresentation === presentation) activePresentation = null
            }
        }

    private fun setMediaMetricsMonitor(
        presentation: DefaultCarLifePresentation,
        monitor: com.geekplay.media.MediaMetricsMonitor?,
    ) = synchronized(operationLock) {
        if (activePresentation !== presentation || (closeRequested.get() && monitor != null)) return@synchronized
        media.setMediaMetricsMonitor(monitor)
    }

    private fun sendTouch(
        presentation: DefaultCarLifePresentation,
        action: Int,
        viewX: Float,
        viewY: Float,
        pointerX: Float?,
        pointerY: Float?,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (!isActive(presentation)) return false
        val command = TouchCommand(
            presentation = presentation,
            action = action,
            viewX = viewX,
            viewY = viewY,
            pointerX = pointerX,
            pointerY = pointerY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
        )
        if (action == MotionEvent.ACTION_MOVE) {
            return enqueueLatestTouchMove(command)
        }
        touchMetrics.recordSubmitted(wasCoalesced = false, boundary = true)
        logTouchMetricsIfDue()
        val pendingMove = synchronized(touchDispatchLock) {
            touchMoveDrainGeneration++
            touchMoveDrainScheduled = false
            pendingTouchMove.also { pendingTouchMove = null }
        }
        return presentationDispatcher.dispatch {
            pendingMove?.let(::dispatchTouch)
            dispatchTouch(command)
        }
    }

    private fun enqueueLatestTouchMove(command: TouchCommand): Boolean =
        synchronized(touchDispatchLock) {
            pendingTouchMove = command
            if (touchMoveDrainScheduled) {
                touchMetrics.recordSubmitted(wasCoalesced = true, boundary = false)
                logTouchMetricsIfDue()
                return@synchronized true
            }
            touchMetrics.recordSubmitted(wasCoalesced = false, boundary = false)
            logTouchMetricsIfDue()
            scheduleTouchMoveDrainLocked()
        }

    private fun scheduleTouchMoveDrainLocked(): Boolean {
        touchMoveDrainScheduled = true
        val generation = ++touchMoveDrainGeneration
        if (presentationDispatcher.dispatch { drainTouchMove(generation) }) return true
        if (touchMoveDrainGeneration == generation) {
            pendingTouchMove = null
            touchMoveDrainScheduled = false
        }
        touchMetrics.recordDropped()
        logTouchMetricsIfDue()
        return false
    }

    private fun drainTouchMove(generation: Long) {
        val command = synchronized(touchDispatchLock) {
            if (
                !touchMoveDrainScheduled ||
                touchMoveDrainGeneration != generation
            ) {
                return@synchronized null
            }
            touchMoveDrainScheduled = false
            pendingTouchMove.also { pendingTouchMove = null }
        } ?: return
        dispatchTouch(command)
        synchronized(touchDispatchLock) {
            if (pendingTouchMove != null && !touchMoveDrainScheduled) {
                scheduleTouchMoveDrainLocked()
            }
        }
    }

    private fun dispatchTouch(command: TouchCommand) {
        if (!isActive(command.presentation)) {
            touchMetrics.recordDropped()
            logTouchMetricsIfDue()
            return
        }
        val sent = media.sendTouch(
            command.action,
            command.viewX,
            command.viewY,
            command.pointerX,
            command.pointerY,
            command.viewWidth,
            command.viewHeight,
        )
        touchMetrics.recordDispatched()
        if (!sent) touchMetrics.recordDropped()
        logTouchMetricsIfDue()
    }

    private fun logTouchMetricsIfDue() {
        val snapshot = touchMetrics.snapshotIfDue() ?: return
        if (snapshot.submitted + snapshot.dispatched + snapshot.dropped == 0L) return
        Log.i(
            TAG,
            "touch submitted=${snapshot.submitted} coalesced=${snapshot.coalesced} " +
                "dispatched=${snapshot.dispatched} dropped=${snapshot.dropped} " +
                "boundaries=${snapshot.boundaries}",
        )
    }

    private fun sendMediaCommand(command: com.geekplay.media.ProjectionMediaCommand): Boolean = sendHardKey(
        when (command) {
            com.geekplay.media.ProjectionMediaCommand.PLAY -> CarLifeHardKeyCode.MEDIA_START
            com.geekplay.media.ProjectionMediaCommand.PAUSE -> CarLifeHardKeyCode.MEDIA_STOP
            com.geekplay.media.ProjectionMediaCommand.NEXT -> CarLifeHardKeyCode.NEXT_TRACK
            com.geekplay.media.ProjectionMediaCommand.PREVIOUS -> CarLifeHardKeyCode.PREVIOUS_TRACK
        },
    )

    private fun sendHardKey(keyCode: Int): Boolean {
        if (!isProtocolActive()) return false
        return presentationDispatcher.dispatch {
            if (isProtocolActive()) media.sendHardKey(keyCode)
        }
    }

    private fun isActive(presentation: DefaultCarLifePresentation): Boolean =
        synchronized(stateLock) {
            !closeRequested.get() && activePresentation === presentation
        }

    private fun isProtocolActive(): Boolean =
        synchronized(stateLock) {
            !closeRequested.get() && sessionActive && !sessionEnded
        }

    private fun detachRetiredSurface(surface: Surface) {
        presentationDispatcher.dispatch { media.detachSurface(surface) }
    }

    private inner class DefaultCarLifePresentation(
        private val session: DefaultCarLifeSession,
        val observer: CarLifeSessionObserver,
    ) : CarLifePresentation {
        var surface: Surface? = null
        private var retired = false

        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
            if (!retired) session.setMediaMetricsMonitor(this, monitor)
        }

        override fun replaceSurface(surface: Surface?) {
            if (!retired) session.replaceSurface(this, surface)
        }

        override fun detachSurface(surface: Surface) {
            if (!retired) session.detachSurface(this, surface)
        }

        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean =
            sendTouch(
                action = action,
                viewX = viewX,
                viewY = viewY,
                pointerX = null,
                pointerY = null,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            )

        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            pointerX: Float?,
            pointerY: Float?,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean =
            !retired && session.sendTouch(
                this,
                action,
                viewX,
                viewY,
                pointerX,
                pointerY,
                viewWidth,
                viewHeight,
            )

        override fun close() {
            if (!retired) session.closePresentation(this)
        }

        fun retire() {
            if (retired) return
            retired = true
            session.setMediaMetricsMonitor(this, null)
            surface?.let(session::detachRetiredSurface)
            surface = null
        }

        fun replay(state: ReplayState) {
            if (state.sessionActive) observer.onSessionActive()
            state.status?.let(observer::onStatus)
            if (state.screenStreamActive) observer.onScreenStreamChanged(true)
            if (state.sessionEnded) observer.onSessionEnded()
        }
    }

    private data class ReplayState(
        val status: CarLifeStatus?,
        val sessionActive: Boolean,
        val sessionEnded: Boolean,
        val screenStreamActive: Boolean,
    )

    private data class TouchCommand(
        val presentation: DefaultCarLifePresentation,
        val action: Int,
        val viewX: Float,
        val viewY: Float,
        val pointerX: Float?,
        val pointerY: Float?,
        val viewWidth: Int,
        val viewHeight: Int,
    )

    companion object {
        const val HANDSHAKE_WRITE_TIMEOUT_MILLIS = 3_000L
        const val TAG = "CarLifeSession"
        const val FRAME_READ_TIMEOUT_MILLIS = 1_000L
        const val PROTOCOL_TIMEOUT_MILLIS = 20_000L
        const val MEDIA_START_TIMEOUT_MILLIS = 15_000L
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val HEARTBEAT_START_PROGRESS = 30
        const val HEARTBEAT_INITIAL_DELAY_MILLIS = 10L
        const val HEARTBEAT_INTERVAL_MILLIS = 1_000L
    }
}
