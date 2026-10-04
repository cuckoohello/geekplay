package com.shilapi.xcertplay.androidlink

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import java.io.Closeable
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AndroidLinkController(
    context: Context,
    private val displayConfig: AndroidLinkDisplayConfig,
    private val microphoneSupported: Boolean,
    private val listener: AndroidLinkProjectionListener,
    private val reportStatus: (AndroidLinkStatus) -> Unit,
    private val projectionRuntime: AndroidLinkProjectionRuntime =
        NativeAndroidLinkProjectionRuntime(),
) : Closeable {
    private enum class Phase {
        IDLE,
        PERMISSION,
        SWITCHING,
        WAITING_ACCESSORY,
        OPENING_ACCESSORY,
        WAITING_PHONE,
        AUTHENTICATING,
        STARTING_CHANNELS,
        PREPARING_DISPLAY,
        RUNNING,
        FAILED,
        CLOSED,
    }

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val workers: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "android-link-controller").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val timeoutGeneration = AtomicInteger(0)
    private val stateLock = Any()
    private val carId = loadOrCreateCarId(appContext)
    private var phase = Phase.IDLE
    private var currentDeviceName: String? = null
    private var accessoryHost: AndroidAccessoryHost? = null
    private var accessorySession: AndroidAccessorySession? = null
    private var multiplexer: AoaSocketMultiplexer? = null
    private var authServer: AndroidLinkAuthServer? = null
    private var protocolChannels: AndroidLinkProtocolChannels? = null
    private var sessionKey: ByteArray? = null
    private var certificate: AndroidLinkCertificate? = null
    private var permissionReceiver: Closeable? = null
    private var attachReceiver: Closeable? = null
    private var detachReceiver: Closeable? = null
    @Volatile private var firstVideoDataSeen = false
    private var controlReady = false
    private var runtimeStarted = false

    fun start(initialDevice: UsbDevice? = null) {
        if (closed.get()) return
        report(AndroidLinkStatus.IdentifyingDevice)
        val loadedCertificate = try {
            AndroidLinkCertificate.load(appContext)
        } catch (error: Throwable) {
            fail(AndroidLinkFailureKind.CERTIFICATE_MISSING, error, retryable = false)
            return
        }
        certificate = loadedCertificate
        val identity = AndroidAccessoryIdentity(
            carId = carId.toHex(),
            modelId = loadedCertificate.modelId,
            carName = loadedCertificate.shortName,
            usbPin = Base64.encodeToString(carId, Base64.NO_WRAP),
        )
        accessoryHost = AndroidAccessoryHost(appContext, usbManager, identity)
        registerReceivers()
        val device = initialDevice?.takeIf {
            UsbProjectionDeviceClassifier.isAndroidLinkDevice(it.vendorId, it.productId)
        } ?: accessoryHost?.discover()?.firstOrNull()
        if (device == null) {
            fail(
                AndroidLinkFailureKind.DEVICE_DETACHED,
                IllegalStateException("Recognized Android phone is no longer attached"),
            )
            return
        }
        beginPermission(device)
    }

    fun onUsbIntent(intent: Intent) {
        if (closed.get()) return
        val host = accessoryHost ?: return
        host.parseAttachedDevice(intent)?.let(::onAttached)
        host.parseDetachedDevice(intent)?.let(::onDetached)
    }

    fun retry() {
        if (closed.get()) return
        closeRunResources()
        synchronized(stateLock) { phase = Phase.IDLE }
        start()
    }

    fun notifyFirstFrameRendered() {
        if (closed.get() || firstVideoDataSeen) return
        firstVideoDataSeen = true
        timeoutGeneration.incrementAndGet()
        synchronized(stateLock) { phase = Phase.RUNNING }
        report(AndroidLinkStatus.Running)
    }

    fun notifyMediaFailure(error: Throwable) {
        fail(AndroidLinkFailureKind.INTERNAL, error)
    }

    fun sendTouch(
        action: Int,
        displayWidth: Int,
        displayHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        pointers: List<AndroidLinkTouchPoint>,
    ): Boolean = projectionRuntime.sendTouch(
        action,
        displayWidth,
        displayHeight,
        sourceWidth,
        sourceHeight,
        pointers,
    )

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(stateLock) { phase = Phase.CLOSED }
        timeoutGeneration.incrementAndGet()
        AndroidLinkUsbTransition.clear(appContext)
        closeRunResources()
        permissionReceiver?.close()
        permissionReceiver = null
        attachReceiver?.close()
        attachReceiver = null
        detachReceiver?.close()
        detachReceiver = null
        workers.shutdownNow()
    }

    private fun registerReceivers() {
        val host = accessoryHost ?: return
        if (permissionReceiver == null) {
            permissionReceiver = host.registerPermissionReceiver(::onPermissionResult)
        }
        if (attachReceiver == null) {
            attachReceiver = host.registerAttachReceiver(::onAttached)
        }
        if (detachReceiver == null) {
            detachReceiver = host.registerDetachReceiver(::onDetached)
        }
    }

    private fun beginPermission(device: UsbDevice) {
        if (closed.get()) return
        currentDeviceName = device.deviceName
        synchronized(stateLock) { phase = Phase.PERMISSION }
        try {
            if (requireNotNull(accessoryHost).requestPermission(device)) {
                report(AndroidLinkStatus.RequestingUsbPermission)
                val expectedDeviceName = device.deviceName
                scheduleTimeout(PERMISSION_TIMEOUT_MILLIS) {
                    if (currentPhase() == Phase.PERMISSION && currentDeviceName == expectedDeviceName) {
                        fail(
                            AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                            IllegalStateException("USB permission was not granted"),
                        )
                    }
                }
            } else {
                onPermissionGranted(device)
            }
        } catch (error: Throwable) {
            fail(mapUsbFailure(error), error)
        }
    }

    private fun onPermissionResult(result: AndroidAccessoryHost.PermissionResult) {
        if (closed.get() || currentPhase() != Phase.PERMISSION) return
        when (result) {
            is AndroidAccessoryHost.PermissionResult.Granted -> onPermissionGranted(result.device)
            is AndroidAccessoryHost.PermissionResult.Denied -> fail(
                AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                IllegalStateException("USB permission was denied"),
            )
        }
    }

    private fun onPermissionGranted(device: UsbDevice) {
        timeoutGeneration.incrementAndGet()
        if (UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
            openAccessory(device)
        } else {
            switchToAccessory(device)
        }
    }

    private fun switchToAccessory(device: UsbDevice) {
        synchronized(stateLock) { phase = Phase.SWITCHING }
        AndroidLinkUsbTransition.markExpected(appContext)
        report(AndroidLinkStatus.SwitchingUsbMode)
        requireNotNull(accessoryHost).enterAccessoryModeAsync(device, workers) { result ->
            if (closed.get()) return@enterAccessoryModeAsync
            when (result) {
                is AndroidAccessoryHost.AccessoryTransition.AlreadyAccessory ->
                    openAccessory(result.device)
                AndroidAccessoryHost.AccessoryTransition.ReenumerationRequested -> {
                    synchronized(stateLock) { phase = Phase.WAITING_ACCESSORY }
                    report(AndroidLinkStatus.WaitingForAccessory)
                    scheduleTimeout(ACCESSORY_REENUMERATION_TIMEOUT_MILLIS) {
                        if (currentPhase() == Phase.WAITING_ACCESSORY) {
                            fail(
                                AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                                IllegalStateException(
                                    "Phone did not reappear in Android accessory mode",
                                ),
                            )
                        }
                    }
                }
                is AndroidAccessoryHost.AccessoryTransition.Failed ->
                    fail(result.error.kind, result.error)
            }
        }
    }

    private fun onAttached(device: UsbDevice) {
        if (closed.get()) return
        when (currentPhase()) {
            Phase.WAITING_ACCESSORY -> {
                if (!UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
                    return
                }
                timeoutGeneration.incrementAndGet()
                beginPermission(device)
            }
            Phase.IDLE -> beginPermission(device)
            else -> Unit
        }
    }

    private fun onDetached(device: UsbDevice) {
        if (closed.get() || device.deviceName != currentDeviceName) return
        when (currentPhase()) {
            Phase.SWITCHING,
            Phase.WAITING_ACCESSORY -> Unit
            Phase.IDLE,
            Phase.CLOSED,
            Phase.FAILED -> Unit
            else -> fail(
                AndroidLinkFailureKind.DEVICE_DETACHED,
                IllegalStateException("Android phone was disconnected"),
            )
        }
    }

    private fun openAccessory(device: UsbDevice) {
        synchronized(stateLock) { phase = Phase.OPENING_ACCESSORY }
        currentDeviceName = device.deviceName
        workers.execute {
            try {
                val session = requireNotNull(accessoryHost).openAccessorySession(device)
                if (closed.get()) {
                    session.close()
                    return@execute
                }
                accessorySession = session
                AndroidLinkUsbTransition.clear(appContext)
                val mux = AoaSocketMultiplexer(
                    stream = session,
                    onNetworkReady = ::onAoaNetworkReady,
                    onFailure = { fail(AndroidLinkFailureKind.USB_IO, it) },
                )
                multiplexer = mux
                synchronized(stateLock) { phase = Phase.WAITING_PHONE }
                report(AndroidLinkStatus.WaitingForPhoneConfirmation)
                mux.start()
                scheduleTimeout(PHONE_CONFIRMATION_TIMEOUT_MILLIS) {
                    if (currentPhase() == Phase.WAITING_PHONE) {
                        fail(
                            AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT,
                            IllegalStateException("Phone did not confirm the ICCOA connection"),
                        )
                    }
                }
            } catch (error: Throwable) {
                fail(mapUsbFailure(error), error)
            }
        }
    }

    private fun onAoaNetworkReady() {
        if (closed.get() || currentPhase() != Phase.WAITING_PHONE) return
        timeoutGeneration.incrementAndGet()
        synchronized(stateLock) { phase = Phase.AUTHENTICATING }
        report(AndroidLinkStatus.Authenticating)
        val mux = multiplexer ?: return
        val pin = Base64.encodeToString(carId, Base64.NO_WRAP).toByteArray(Charsets.UTF_8)
        val server = AndroidLinkAuthServer(
            mux = mux,
            negotiator = AndroidLinkKeyNegotiator(pin, AndroidLinkPairingStore(appContext)),
            executor = workers,
            onPhoneIdentified = {
                if (currentPhase() == Phase.AUTHENTICATING) {
                    report(AndroidLinkStatus.Authenticating)
                }
            },
            onUserConfirmationRequired = {
                synchronized(stateLock) { phase = Phase.WAITING_PHONE }
                report(AndroidLinkStatus.WaitingForPhoneConfirmation)
                scheduleTimeout(PHONE_CONFIRMATION_TIMEOUT_MILLIS) {
                    if (currentPhase() == Phase.WAITING_PHONE) {
                        fail(
                            AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT,
                            IllegalStateException("Phone confirmation timed out"),
                        )
                    }
                }
            },
            onAuthenticated = ::onAuthenticated,
            onFailure = {
                fail(AndroidLinkFailureKind.AUTHENTICATION_FAILED, it)
            },
        )
        authServer = server
        server.start()
        scheduleTimeout(AUTHENTICATION_TIMEOUT_MILLIS) {
            if (currentPhase() == Phase.AUTHENTICATING) {
                fail(
                    AndroidLinkFailureKind.AUTHENTICATION_FAILED,
                    IllegalStateException("ICCOA authentication timed out"),
                )
            }
        }
    }

    private fun onAuthenticated(success: AndroidLinkAuthSuccess) {
        if (closed.get()) return
        timeoutGeneration.incrementAndGet()
        sessionKey = success.sessionKey.copyOf()
        synchronized(stateLock) { phase = Phase.STARTING_CHANNELS }
        report(AndroidLinkStatus.SendingCertificate)
        val channels = AndroidLinkProtocolChannels(
            sessionKey = success.sessionKey.copyOf(),
            certificate = requireNotNull(certificate),
            config = AndroidLinkHeadUnitConfig(
                carId = carId.copyOf(),
                display = displayConfig,
                microphoneSupported = microphoneSupported,
            ),
            onCertificateSent = {
                if (currentPhase() == Phase.STARTING_CHANNELS) {
                    synchronized(stateLock) { phase = Phase.PREPARING_DISPLAY }
                    report(AndroidLinkStatus.PreparingDisplay)
                }
            },
            onControlReady = {
                controlReady = true
                maybeSendForeground()
            },
            onFailure = { kind, error -> fail(kind, error) },
        )
        protocolChannels = channels
        channels.start()
        startProjectionRuntime(success.sessionKey)
    }

    private fun startProjectionRuntime(key: ByteArray) {
        if (!projectionRuntime.start(
                display = displayConfig,
                sessionKey = key,
                listener = object : AndroidLinkProjectionListener {
                    override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
                        listener.onVideoConfigured(mimeType, width, height)
                        maybeSendForeground()
                    }

                    override fun onVideoData(data: ByteArray) {
                        listener.onVideoData(data)
                    }

                    override fun onAudioConfigured(
                        mimeType: String,
                        sampleRate: Int,
                        channelCount: Int,
                    ) {
                        listener.onAudioConfigured(mimeType, sampleRate, channelCount)
                    }

                    override fun onAudioData(audioType: Int, data: ByteArray) {
                        listener.onAudioData(audioType, data)
                    }

                    override fun onProjectionStopped() {
                        listener.onProjectionStopped()
                        if (!closed.get()) {
                            fail(
                                AndroidLinkFailureKind.RTSP_TIMEOUT,
                                IllegalStateException("ICCOA display session stopped"),
                            )
                        }
                    }
                },
            )
        ) {
            fail(
                AndroidLinkFailureKind.MEDIA_RUNTIME_UNAVAILABLE,
                IllegalStateException("ICCOA WFD runtime is unavailable for this CPU"),
                retryable = false,
            )
            return
        }
        runtimeStarted = true
        synchronized(stateLock) {
            if (phase == Phase.STARTING_CHANNELS) phase = Phase.PREPARING_DISPLAY
        }
        report(AndroidLinkStatus.PreparingDisplay)
        maybeSendForeground()
        scheduleTimeout(RTSP_TIMEOUT_MILLIS) {
            if (!firstVideoDataSeen &&
                currentPhase() in setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY)
            ) {
                fail(
                    AndroidLinkFailureKind.RTSP_TIMEOUT,
                    IllegalStateException("Timed out waiting for the ICCOA display stream"),
                )
            }
        }
    }

    private fun maybeSendForeground() {
        if (controlReady && runtimeStarted) {
            protocolChannels?.sendForeground()
        }
    }

    private fun scheduleTimeout(delayMillis: Long, action: () -> Unit) {
        val generation = timeoutGeneration.incrementAndGet()
        mainHandler.postDelayed({
            if (!closed.get() && generation == timeoutGeneration.get()) action()
        }, delayMillis)
    }

    private fun fail(
        kind: AndroidLinkFailureKind,
        error: Throwable,
        retryable: Boolean = true,
    ) {
        if (closed.get()) return
        val shouldReport = synchronized(stateLock) {
            if (phase == Phase.FAILED || phase == Phase.CLOSED) false
            else {
                phase = Phase.FAILED
                true
            }
        }
        if (!shouldReport) return
        timeoutGeneration.incrementAndGet()
        AndroidLinkUsbTransition.clear(appContext)
        Log.w(TAG, "ICCOA connection failed kind=$kind detail=${error.message}", error)
        closeRunResources()
        report(
            AndroidLinkStatus.Failed(
                AndroidLinkFailure(
                    kind = kind,
                    detail = error.message,
                    retryable = retryable,
                ),
            ),
        )
    }

    private fun closeRunResources() {
        runCatching { projectionRuntime.close() }
        runCatching { protocolChannels?.close() }
        protocolChannels = null
        runCatching { authServer?.close() }
        authServer = null
        runCatching { multiplexer?.close() }
        multiplexer = null
        runCatching { accessorySession?.close() }
        accessorySession = null
        sessionKey?.fill(0)
        sessionKey = null
        firstVideoDataSeen = false
        controlReady = false
        runtimeStarted = false
    }

    private fun currentPhase(): Phase = synchronized(stateLock) { phase }

    private fun report(status: AndroidLinkStatus) {
        mainHandler.post {
            if (!closed.get()) reportStatus(status)
        }
    }

    private fun mapUsbFailure(error: Throwable): AndroidLinkFailureKind =
        (error as? AndroidAccessoryException)?.kind ?: AndroidLinkFailureKind.USB_IO

    private fun loadOrCreateCarId(context: Context): ByteArray {
        val preferences = context.getSharedPreferences(CAR_ID_PREFERENCES, Context.MODE_PRIVATE)
        val stored = preferences.getString(CAR_ID_KEY, null)
        if (stored != null) {
            runCatching { Base64.decode(stored, Base64.DEFAULT) }
                .getOrNull()
                ?.takeIf { it.size == CAR_ID_SIZE }
                ?.let { return it }
        }
        return ByteArray(CAR_ID_SIZE).also {
            SecureRandom().nextBytes(it)
            preferences.edit()
                .putString(CAR_ID_KEY, Base64.encodeToString(it, Base64.NO_WRAP))
                .apply()
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

    companion object {
        private const val TAG = "android-link"
        private const val CAR_ID_PREFERENCES = "android_link_identity"
        private const val CAR_ID_KEY = "car_id"
        private const val CAR_ID_SIZE = 6
        private const val PERMISSION_TIMEOUT_MILLIS = 20_000L
        private const val ACCESSORY_REENUMERATION_TIMEOUT_MILLIS = 10_000L
        private const val PHONE_CONFIRMATION_TIMEOUT_MILLIS = 15_000L
        private const val AUTHENTICATION_TIMEOUT_MILLIS = 20_000L
        private const val RTSP_TIMEOUT_MILLIS = 20_000L
    }
}
