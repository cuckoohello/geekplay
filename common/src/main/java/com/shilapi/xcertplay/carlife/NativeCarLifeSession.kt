package com.shilapi.xcertplay.carlife

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.View
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object NativeCarLifeSessionFactory : CarLifeSessionFactory {
    override fun create(
        context: Context,
        transport: CarLifeTransport,
        usbDevice: UsbDevice?,
        listener: CarLifeSessionListener,
    ): CarLifeSession {
        return when (transport) {
            CarLifeTransport.USB_AOA -> createUsbSession(context, usbDevice, listener)
            CarLifeTransport.WIFI_HOTSPOT -> WifiHotspotCarLifeSession(
                activity = context,
                listener = listener,
                handshake = CarLifeHandshake(
                    handshakeConfig(context, CarLifeTransport.WIFI_HOTSPOT),
                ),
            )
            CarLifeTransport.WIFI_DIRECT -> WifiHotspotCarLifeSession(
                activity = context,
                listener = listener,
                handshake = CarLifeHandshake(
                    handshakeConfig(context, CarLifeTransport.WIFI_DIRECT),
                ),
                discoveryMode = CarLifeWifiDiscoveryMode.EXPLICIT_IP,
            )
        }
    }

    private fun createUsbSession(
        context: Context,
        usbDevice: UsbDevice?,
        listener: CarLifeSessionListener,
    ): CarLifeSession {
        if (usbDevice == null) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.AOA_UNSUPPORTED,
                "A CarLife USB session requires an accessory device",
            )
        }
        return NativeCarLifeSession(
            activity = context,
            usbDevice = usbDevice,
            listener = listener,
            streamFactory = AndroidCarLifeUsbStreamFactory,
            handshake = CarLifeHandshake(
                handshakeConfig(context, CarLifeTransport.USB_AOA),
            ),
        )
    }

    internal fun handshakeConfig(
        context: Context,
        transport: CarLifeTransport,
    ): CarLifeHandshakeConfig {
        val metrics = context.resources.displayMetrics
        val width = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost(1920)
        val height = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost(1080)
        val videoWidth = if (transport == CarLifeTransport.WIFI_HOTSPOT) {
            width.coerceAtMost(HOTSPOT_MAX_VIDEO_WIDTH)
        } else {
            width
        }
        val videoHeight = if (videoWidth < width) {
            ((height.toLong() * videoWidth / width).toInt() and -2).coerceAtLeast(2)
        } else {
            height
        }
        val supportedAbis = Build.SUPPORTED_ABIS.orEmpty()
        return CarLifeHandshakeConfig(
            statistics = CarLifeStatisticsInfo(
                cuid = CARLIFE_NON_DEVICE_CUID,
                versionName = CARLIFE_SDK_VERSION_NAME,
                versionCode = CARLIFE_SDK_VERSION_CODE,
                channel = CARLIFE_SDK_CHANNEL,
                connectCount = 0,
                connectSuccessCount = 0,
                connectTimeMillis = 0,
            ),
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
                width = videoWidth,
                height = videoHeight,
                frameRate = 30,
            ),
            featureConfig = CarLifeFeatureConfigList(
                features = listOf(
                    CarLifeFeatureConfig(
                        key = FEATURE_CONNECT_TYPE,
                        value = connectType(transport),
                    ),
                ),
            ),
            vehicleInfo = CarLifeVehicleInfoList(
                modules = if (AirPlayPersistence.loadLocationReportingEnabled(context)) {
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

    private fun connectType(transport: CarLifeTransport): Int =
        when (transport) {
            CarLifeTransport.USB_AOA -> CONNECT_TYPE_USB
            CarLifeTransport.WIFI_HOTSPOT -> CONNECT_TYPE_WIFI_HOTSPOT
            CarLifeTransport.WIFI_DIRECT -> CONNECT_TYPE_WIFI_DIRECT
        }

    // Match the identity shipped in the pinned CarLife 4.0 vehicle SDK.
    private const val CARLIFE_SDK_CHANNEL = "20352101"
    private const val CARLIFE_NON_DEVICE_CUID = "12345678"
    private const val CARLIFE_SDK_VERSION_NAME = "4.0.0"
    private const val CARLIFE_SDK_VERSION_CODE = 16
    private const val FEATURE_CONNECT_TYPE = "CONNECT_TYPE"
    private const val CONNECT_TYPE_USB = 2
    private const val CONNECT_TYPE_WIFI_HOTSPOT = 5
    private const val CONNECT_TYPE_WIFI_DIRECT = 9
    private const val HOTSPOT_MAX_VIDEO_WIDTH = 1280
    private const val VEHICLE_INFO_SUPPORTED = 1
}

internal class NativeCarLifeSession(
    activity: Context,
    private val usbDevice: UsbDevice?,
    private val listener: CarLifeSessionListener,
    private val streamFactory: CarLifeUsbStreamFactory,
    private val handshake: CarLifeHandshake,
    projectionFactory: CarLifeProjectionFactory = AndroidCarLifeProjectionFactory,
    hudFactory: CarLifeHudFactory = AndroidCarLifeHudFactory,
    gpsPublisherFactory: CarLifeGpsPublisherFactory = AndroidCarLifeGpsPublisherFactory,
    themePublisherFactory: CarLifeThemePublisherFactory =
        AndroidCarLifeThemePublisherFactory,
) : CarLifeSession {
    private val appContext = activity.applicationContext
    private val usbManager =
        appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carlife-native-usb").apply { isDaemon = true }
    }
    private val heartbeatWorker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "carlife-native-heartbeat").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val heartbeatStarted = AtomicBoolean(false)
    private val sendLock = Any()
    private val frameSender = CarLifeFrameSender(::sendProjectionFrame)
    private val themePublisher = themePublisherFactory.create(appContext, frameSender)
    private val projection = projectionFactory.create(
        appContext,
        handshake.videoEncoderInfo,
        frameSender,
    )
    private val hud = hudFactory.create(appContext, frameSender)
    private val gpsPublisher = gpsPublisherFactory.create(appContext, frameSender)

    override val projectionView: View = projection.view

    @Volatile
    private var stream: BlockingDuplexByteStream? = null

    override fun start() {
        if (closed.get() || !started.compareAndSet(false, true)) return
        worker.execute(::runSession)
    }

    override fun onResume() = Unit

    override fun onPause() = Unit

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        heartbeatWorker.shutdownNow()
        runCatching { themePublisher.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife theme publisher", error) }
        runCatching { gpsPublisher.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife GPS publisher", error) }
        runCatching { hud.close() }
            .onFailure { error -> Log.w(TAG, "Could not close CarLife HUD", error) }
        stream?.let { runCatching { it.close() } }
        stream = null
        projection.close()
        worker.shutdownNow()
    }

    private fun runSession() {
        var terminalEventReported = false
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            val activeStream = streamFactory.open(usbManager, usbDevice)
            if (closed.get()) {
                activeStream.close()
                return
            }
            stream = activeStream
            Log.i(TAG, "USB transport attached")
            listener.onAttached()
            if (!applyOutput(activeStream, handshake.start())) {
                terminalEventReported = true
                return
            }

            val reader = CarLifeFrameReader(activeStream)
            while (!closed.get()) {
                val output = try {
                    val frame = reader.read(FRAME_READ_TIMEOUT_MILLIS)
                    if (
                        frame.channel == CarLifeChannel.COMMAND ||
                        (
                            frame.serviceType == CarLifeService.VIDEO_DATA &&
                                handshake.state != CarLifeHandshakeState.STREAMING
                            )
                    ) {
                        Log.i(
                            TAG,
                            "rx channel=${frame.channel} " +
                                "service=${frame.serviceType} payload=${frame.payload.size}",
                        )
                    }
                    hud.accept(frame)
                    projection.accept(frame)
                    when {
                        frame.channel == CarLifeChannel.COMMAND -> handshake.accept(frame)
                        frame.channel == CarLifeChannel.VIDEO &&
                            handshake.state != CarLifeHandshakeState.STREAMING ->
                            handshake.accept(frame)
                        else -> CarLifeHandshakeOutput.EMPTY
                    }
                } catch (_: SocketTimeoutException) {
                    CarLifeHandshakeOutput.EMPTY
                }
                if (!applyOutput(activeStream, output)) {
                    terminalEventReported = true
                    return
                }
            }
        } catch (_: EOFException) {
            if (!closed.get() && !terminalEventReported) listener.onDetached()
        } catch (error: Throwable) {
            if (!closed.get() && !terminalEventReported) {
                Log.w(TAG, "Native CarLife session stopped", error)
                listener.onRuntimeFailure(error)
            }
        } finally {
            runCatching { hud.close() }
                .onFailure { error -> Log.w(TAG, "Could not close CarLife HUD", error) }
            heartbeatWorker.shutdownNow()
            val owned = stream
            stream = null
            runCatching { owned?.close() }
        }
    }

    private fun applyOutput(
        activeStream: BlockingDuplexByteStream,
        output: CarLifeHandshakeOutput,
    ): Boolean {
        output.frames.forEach { frame ->
            Log.i(
                TAG,
                "tx channel=${frame.channel} " +
                    "service=${frame.serviceType} payload=${frame.payload.size}",
            )
            sendFrame(activeStream, frame)
        }
        output.events.forEach { event ->
            when (event) {
                is CarLifeHandshakeEvent.Progress -> {
                    listener.onProgress(event.percent)
                    if (event.percent >= HEARTBEAT_START_PROGRESS) {
                        startHeartbeat(activeStream)
                    }
                }
                is CarLifeHandshakeEvent.VideoInitialized ->
                    projection.onVideoInitialized(event.videoInfo)
                is CarLifeHandshakeEvent.GpsReportingChanged -> {
                    gpsPublisher.setReportingEnabled(event.enabled)
                    Log.i(
                        TAG,
                        "GPS reporting ${if (event.enabled) "started" else "stopped"} by phone",
                    )
                }
                CarLifeHandshakeEvent.Established -> {
                    themePublisher.onEstablished()
                    listener.onEstablished()
                    hud.onEstablished()
                    runCatching { gpsPublisher.start() }
                        .onFailure { error ->
                            Log.w(TAG, "Could not start CarLife GPS publisher", error)
                        }
                }
                CarLifeHandshakeEvent.FirstVideoPacket -> {
                    Log.i(TAG, "first video packet received")
                    listener.onFirstVideoPacket()
                }
                CarLifeHandshakeEvent.VersionUnsupported -> {
                    listener.onVersionUnsupported()
                    return false
                }
                CarLifeHandshakeEvent.AuthenticationFailed -> {
                    listener.onAuthenticationFailed()
                    return false
                }
            }
        }
        return true
    }

    private fun startHeartbeat(activeStream: BlockingDuplexByteStream) {
        if (closed.get() || !heartbeatStarted.compareAndSet(false, true)) return
        heartbeatWorker.scheduleWithFixedDelay(
            heartbeat@{
                if (closed.get() || stream !== activeStream) return@heartbeat
                try {
                    val nowMillis = System.currentTimeMillis()
                    sendFrame(
                        activeStream,
                        handshake.heartbeat((nowMillis and 0x7fffffff).toInt()),
                    )
                } catch (error: Throwable) {
                    if (!closed.get()) {
                        Log.w(TAG, "Could not send CarLife heartbeat", error)
                        listener.onRuntimeFailure(error)
                        close()
                    }
                }
            },
            HEARTBEAT_INITIAL_DELAY_MILLIS,
            HEARTBEAT_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun sendProjectionFrame(frame: CarLifeFrame): Boolean {
        val activeStream = stream ?: return false
        return runCatching {
            sendFrame(activeStream, frame)
            true
        }.onFailure { error ->
            Log.w(TAG, "Could not send projection frame service=${frame.serviceType}", error)
        }.getOrDefault(false)
    }

    private fun sendFrame(activeStream: BlockingDuplexByteStream, frame: CarLifeFrame) {
        synchronized(sendLock) {
            activeStream.send(CarLifeFrameCodec.encode(frame))
        }
    }

    override fun sendHardKey(keyCode: Int): Boolean = projection.sendHardKey(keyCode)

    companion object {
        private const val TAG = "NativeCarLife"
        private const val FRAME_READ_TIMEOUT_MILLIS = 1_000L
        private const val HEARTBEAT_START_PROGRESS = 30
        private const val HEARTBEAT_INITIAL_DELAY_MILLIS = 10L
        private const val HEARTBEAT_INTERVAL_MILLIS = 1_000L
    }
}
