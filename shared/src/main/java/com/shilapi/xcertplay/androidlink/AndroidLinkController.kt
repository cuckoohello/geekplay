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

internal fun shouldResetExistingAccessory(expectedAccessoryReenumeration: Boolean): Boolean =
    !expectedAccessoryReenumeration

internal fun prepareAndroidLinkRetry(
    context: Context,
    nowMillis: Long = System.currentTimeMillis(),
) {
    AndroidLinkUsbTransition.markExpected(context, nowMillis)
}

class AndroidLinkController(
    context: Context,
    private val displayConfig: AndroidLinkDisplayConfig,
    private val listener: AndroidLinkProjectionListener,
    private val reportStatus: (AndroidLinkStatus) -> Unit,
    private val projectionRuntime: AndroidLinkProjectionRuntime =
        WiredAndroidLinkProjectionRuntime(),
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
    private val runGeneration = AtomicInteger(0)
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
    private var firstVideoDataSeen = false
    private var controlReady = false
    private var runtimeStarted = false

    fun start(initialDevice: UsbDevice? = null) {
        if (closed.get()) return
        val generation = runGeneration.incrementAndGet()
        synchronized(stateLock) { phase = Phase.IDLE }
        report(generation, AndroidLinkStatus.IdentifyingDevice)
        val loadedCertificate = try {
            AndroidLinkCertificate.load(appContext)
        } catch (error: Throwable) {
            fail(
                generation,
                AndroidLinkFailureKind.CERTIFICATE_MISSING,
                error,
                code = AndroidLinkFailureCode.CERTIFICATE_LOAD_FAILED,
                retryable = false,
            )
            return
        }
        if (!isCurrentRun(generation)) return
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
        } ?: accessoryHost
            ?.discover(AndroidLinkUsbTransition.isExpected(appContext))
            ?.firstOrNull()
        if (device == null) {
            scheduleTimeout(generation, Phase.IDLE, ACCESSORY_REENUMERATION_TIMEOUT_MILLIS) {
                fail(
                    generation,
                    AndroidLinkFailureKind.DEVICE_DETACHED,
                    IllegalStateException("Recognized Android phone is no longer attached"),
                    code = AndroidLinkFailureCode.USB_DEVICE_NOT_FOUND,
                )
            }
            return
        }
        beginPermission(device, generation)
    }

    fun onUsbIntent(intent: Intent) {
        if (closed.get()) return
        val host = accessoryHost ?: return
        host.parseAttachedDevice(intent)?.let(::onAttached)
        host.parseDetachedDevice(intent)?.let(::onDetached)
    }

    fun retry() {
        if (closed.get()) return
        runGeneration.incrementAndGet()
        closeRunResources()
        synchronized(stateLock) { phase = Phase.IDLE }
        prepareAndroidLinkRetry(appContext)
        start()
    }

    fun notifyFirstFrameRendered() {
        val generation = runGeneration.get()
        val transitioned = synchronized(stateLock) {
            if (
                closed.get() ||
                generation != runGeneration.get() ||
                firstVideoDataSeen ||
                phase !in setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY)
            ) {
                false
            } else {
                firstVideoDataSeen = true
                phase = Phase.RUNNING
                true
            }
        }
        if (transitioned) report(generation, AndroidLinkStatus.Running)
    }

    fun notifyMediaFailure(error: Throwable) {
        val generation = runGeneration.get()
        if (isRunInPhase(
                generation,
                setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY, Phase.RUNNING),
            )
        ) {
            fail(
                generation,
                AndroidLinkFailureKind.INTERNAL,
                error,
                code = AndroidLinkFailureCode.MEDIA_DECODER_FAILED,
            )
        }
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
        runGeneration.incrementAndGet()
        synchronized(stateLock) { phase = Phase.CLOSED }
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

    private fun beginPermission(device: UsbDevice, generation: Int) {
        if (!transition(
                generation,
                setOf(Phase.IDLE, Phase.WAITING_ACCESSORY),
                Phase.PERMISSION,
            )
        ) {
            return
        }
        currentDeviceName = device.deviceName
        try {
            if (requireNotNull(accessoryHost).requestPermission(device)) {
                report(generation, AndroidLinkStatus.RequestingUsbPermission)
                val expectedDeviceName = device.deviceName
                scheduleTimeout(generation, Phase.PERMISSION, PERMISSION_TIMEOUT_MILLIS) {
                    if (currentDeviceName == expectedDeviceName) {
                        fail(
                            generation,
                            AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                            IllegalStateException("USB permission was not granted"),
                            code = AndroidLinkFailureCode.USB_PERMISSION_TIMEOUT,
                        )
                    }
                }
            } else {
                onPermissionGranted(device, generation)
            }
        } catch (error: Throwable) {
            failMappedUsbError(generation, error)
        }
    }

    private fun onPermissionResult(result: AndroidAccessoryHost.PermissionResult) {
        val generation = runGeneration.get()
        val device = when (result) {
            is AndroidAccessoryHost.PermissionResult.Granted -> result.device
            is AndroidAccessoryHost.PermissionResult.Denied -> result.device
        }
        if (
            !isRunInPhase(generation, Phase.PERMISSION) ||
            device.deviceName != currentDeviceName
        ) {
            return
        }
        when (result) {
            is AndroidAccessoryHost.PermissionResult.Granted ->
                onPermissionGranted(device, generation)
            is AndroidAccessoryHost.PermissionResult.Denied -> fail(
                generation,
                AndroidLinkFailureKind.USB_PERMISSION_DENIED,
                IllegalStateException("USB permission was denied"),
                code = AndroidLinkFailureCode.USB_PERMISSION_DENIED,
            )
        }
    }

    private fun onPermissionGranted(device: UsbDevice, generation: Int) {
        if (!isRunInPhase(generation, Phase.PERMISSION)) return
        if (UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
            openAccessory(device, generation)
        } else {
            switchToAccessory(device, generation)
        }
    }

    private fun switchToAccessory(device: UsbDevice, generation: Int) {
        if (!transition(generation, Phase.PERMISSION, Phase.SWITCHING)) return
        AndroidLinkUsbTransition.markExpected(appContext)
        report(generation, AndroidLinkStatus.SwitchingUsbMode)
        requireNotNull(accessoryHost).enterAccessoryModeAsync(device, workers) { result ->
            if (!isRunInPhase(generation, Phase.SWITCHING)) return@enterAccessoryModeAsync
            when (result) {
                is AndroidAccessoryHost.AccessoryTransition.AlreadyAccessory ->
                    openAccessory(result.device, generation)
                AndroidAccessoryHost.AccessoryTransition.ReenumerationRequested -> {
                    if (!transition(generation, Phase.SWITCHING, Phase.WAITING_ACCESSORY)) {
                        return@enterAccessoryModeAsync
                    }
                    report(generation, AndroidLinkStatus.WaitingForAccessory)
                    scheduleTimeout(
                        generation,
                        Phase.WAITING_ACCESSORY,
                        ACCESSORY_REENUMERATION_TIMEOUT_MILLIS,
                    ) {
                        fail(
                            generation,
                            AndroidLinkFailureKind.AOA_SWITCH_FAILED,
                            IllegalStateException(
                                "Phone did not reappear in Android accessory mode",
                            ),
                            code = AndroidLinkFailureCode.AOA_REENUMERATION_TIMEOUT,
                        )
                    }
                }
                is AndroidAccessoryHost.AccessoryTransition.Failed ->
                    fail(
                        generation,
                        result.error.kind,
                        result.error,
                        code = result.error.code,
                    )
            }
        }
    }

    private fun onAttached(device: UsbDevice) {
        if (closed.get()) return
        val generation = runGeneration.get()
        when (currentPhase()) {
            Phase.WAITING_ACCESSORY -> {
                if (!UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
                    return
                }
                beginPermission(device, generation)
            }
            Phase.IDLE -> beginPermission(device, generation)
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
                runGeneration.get(),
                AndroidLinkFailureKind.DEVICE_DETACHED,
                IllegalStateException("Android phone was disconnected"),
                code = AndroidLinkFailureCode.USB_DEVICE_DETACHED,
            )
        }
    }

    private fun openAccessory(device: UsbDevice, generation: Int) {
        if (!transition(
                generation,
                setOf(Phase.PERMISSION, Phase.SWITCHING),
                Phase.OPENING_ACCESSORY,
            )
        ) {
            return
        }
        currentDeviceName = device.deviceName
        workers.execute {
            try {
                val expectedAccessoryReenumeration =
                    AndroidLinkUsbTransition.isExpected(appContext)
                val session = requireNotNull(accessoryHost).openAccessorySession(
                    device = device,
                    resetExistingSession = shouldResetExistingAccessory(
                        expectedAccessoryReenumeration,
                    ),
                )
                val mux = AoaSocketMultiplexer(
                    stream = session,
                    onNetworkReady = { onAoaNetworkReady(generation) },
                    onFailure = {
                        fail(
                            generation,
                            AndroidLinkFailureKind.USB_IO,
                            it,
                            code = AndroidLinkFailureCode.AOA_MUX_FAILED,
                        )
                    },
                )
                val published = synchronized(stateLock) {
                    if (
                        closed.get() ||
                        generation != runGeneration.get() ||
                        phase != Phase.OPENING_ACCESSORY
                    ) {
                        false
                    } else {
                        accessorySession = session
                        multiplexer = mux
                        phase = Phase.WAITING_PHONE
                        true
                    }
                }
                if (!published) {
                    mux.close()
                    return@execute
                }
                AndroidLinkUsbTransition.clear(appContext)
                report(generation, AndroidLinkStatus.WaitingForPhoneConfirmation)
                scheduleTimeout(generation, Phase.WAITING_PHONE, PHONE_CONFIRMATION_TIMEOUT_MILLIS) {
                    fail(
                        generation,
                        AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT,
                        IllegalStateException(mux.networkReadiness().diagnosticDetail()),
                        code = AndroidLinkFailureCode.AOA_BOOTSTRAP_TIMEOUT,
                    )
                }
                mux.start()
            } catch (error: Throwable) {
                failMappedUsbError(generation, error)
            }
        }
    }

    private fun onAoaNetworkReady(generation: Int) {
        if (!transition(generation, Phase.WAITING_PHONE, Phase.AUTHENTICATING)) return
        report(generation, AndroidLinkStatus.Authenticating)
        val mux = multiplexer ?: run {
            fail(
                generation,
                AndroidLinkFailureKind.INTERNAL,
                IllegalStateException("ICCOA AOA multiplexer is unavailable"),
                code = AndroidLinkFailureCode.INTERNAL,
            )
            return
        }
        val pin = Base64.encodeToString(carId, Base64.NO_WRAP).toByteArray(Charsets.UTF_8)
        val server = AndroidLinkAuthServer(
            mux = mux,
            negotiator = AndroidLinkKeyNegotiator(pin, AndroidLinkPairingStore(appContext)),
            executor = workers,
            onPhoneIdentified = {
                if (isRunInPhase(generation, Phase.AUTHENTICATING)) {
                    report(generation, AndroidLinkStatus.Authenticating)
                }
            },
            onUserConfirmationRequired = {
                if (transition(generation, Phase.AUTHENTICATING, Phase.WAITING_PHONE)) {
                    report(generation, AndroidLinkStatus.WaitingForPhoneConfirmation)
                    scheduleTimeout(
                        generation,
                        Phase.WAITING_PHONE,
                        PHONE_CONFIRMATION_TIMEOUT_MILLIS,
                    ) {
                        fail(
                            generation,
                            AndroidLinkFailureKind.PHONE_CONFIRMATION_TIMEOUT,
                            IllegalStateException("Phone confirmation timed out"),
                            code = AndroidLinkFailureCode.AUTH_CONFIRMATION_TIMEOUT,
                        )
                    }
                }
            },
            onAuthenticated = { onAuthenticated(it, generation) },
            onFailure = {
                fail(
                    generation,
                    AndroidLinkFailureKind.AUTHENTICATION_FAILED,
                    it,
                    code = AndroidLinkFailureCode.AUTH_PROTOCOL_FAILED,
                )
            },
        )
        val published = synchronized(stateLock) {
            if (generation == runGeneration.get() && phase == Phase.AUTHENTICATING) {
                authServer = server
                true
            } else {
                false
            }
        }
        if (!published) {
            server.close()
            return
        }
        scheduleTimeout(generation, Phase.AUTHENTICATING, AUTHENTICATION_TIMEOUT_MILLIS) {
            fail(
                generation,
                AndroidLinkFailureKind.AUTHENTICATION_FAILED,
                IllegalStateException("ICCOA authentication timed out"),
                code = AndroidLinkFailureCode.AUTH_TIMEOUT,
            )
        }
        server.start()
    }

    private fun onAuthenticated(success: AndroidLinkAuthSuccess, generation: Int) {
        if (!transition(
                generation,
                setOf(Phase.AUTHENTICATING, Phase.WAITING_PHONE),
                Phase.STARTING_CHANNELS,
            )
        ) {
            success.sessionKey.fill(0)
            return
        }
        val controllerSessionKey = success.sessionKey.copyOf()
        val keyPublished = synchronized(stateLock) {
            if (
                generation == runGeneration.get() &&
                phase == Phase.STARTING_CHANNELS
            ) {
                sessionKey = controllerSessionKey
                true
            } else {
                false
            }
        }
        if (!keyPublished) {
            controllerSessionKey.fill(0)
            return
        }
        report(generation, AndroidLinkStatus.SendingCertificate)
        val channels = AndroidLinkProtocolChannels(
            sessionKey = success.sessionKey.copyOf(),
            certificate = requireNotNull(certificate),
            config = AndroidLinkHeadUnitConfig(
                carId = carId.copyOf(),
                display = displayConfig,
                microphoneSupported = false,
            ),
            onCertificateSent = {
                if (transition(generation, Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY)) {
                    report(generation, AndroidLinkStatus.PreparingDisplay)
                }
            },
            onControlReady = {
                val active = synchronized(stateLock) {
                    if (
                        generation == runGeneration.get() &&
                        phase in setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY)
                    ) {
                        controlReady = true
                        true
                    } else {
                        false
                    }
                }
                if (active) maybeSendForeground(generation)
            },
            onFailure = { kind, code, error ->
                fail(generation, kind, error, code = code)
            },
        )
        val published = synchronized(stateLock) {
            if (generation == runGeneration.get() && phase == Phase.STARTING_CHANNELS) {
                protocolChannels = channels
                true
            } else {
                false
            }
        }
        if (!published) {
            channels.close()
            return
        }
        if (!isRunInPhase(generation, Phase.STARTING_CHANNELS)) {
            channels.close()
            return
        }
        channels.start()
        startProjectionRuntime(success.sessionKey, generation)
    }

    private fun startProjectionRuntime(key: ByteArray, generation: Int) {
        scheduleTimeout(
            generation,
            setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY),
            RTSP_TIMEOUT_MILLIS,
        ) {
            if (!firstVideoDataSeen) {
                val diagnostics = projectionRuntime.diagnosticDetail()
                fail(
                    generation,
                    AndroidLinkFailureKind.RTSP_TIMEOUT,
                    IllegalStateException(
                        buildString {
                            append("Timed out waiting for the ICCOA display stream")
                            if (!diagnostics.isNullOrBlank()) append("; $diagnostics")
                        },
                    ),
                    code = AndroidLinkFailureCode.MEDIA_FIRST_FRAME_TIMEOUT,
                )
            }
        }
        val runtimeListener = object : AndroidLinkProjectionListener {
            override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
                if (!isCurrentRun(generation)) return
                listener.onVideoConfigured(mimeType, width, height)
                maybeSendForeground(generation)
            }

            override fun onVideoData(data: ByteArray) {
                if (isCurrentRun(generation)) listener.onVideoData(data)
            }

            override fun onAudioConfigured(
                mimeType: String,
                sampleRate: Int,
                channelCount: Int,
            ) {
                if (isCurrentRun(generation)) {
                    listener.onAudioConfigured(mimeType, sampleRate, channelCount)
                }
            }

            override fun onAudioData(audioType: Int, data: ByteArray) {
                if (isCurrentRun(generation)) listener.onAudioData(audioType, data)
            }

            override fun onProjectionStopped() {
                if (isCurrentRun(generation)) {
                    listener.onProjectionStopped()
                    fail(
                        generation,
                        AndroidLinkFailureKind.RTSP_TIMEOUT,
                        IllegalStateException("ICCOA display session stopped"),
                        code = AndroidLinkFailureCode.RTSP_PLAY_FAILED,
                    )
                }
            }

            override fun onProjectionFailed(failure: AndroidLinkProjectionFailure) {
                if (!isCurrentRun(generation)) return
                fail(
                    generation,
                    failureKind(failure.code),
                    failure.error,
                    code = failure.code,
                )
            }
        }
        if (!isRunInPhase(
                generation,
                setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY),
            )
        ) {
            return
        }
        val started = try {
            projectionRuntime.start(
                display = displayConfig,
                sessionKey = key,
                listener = runtimeListener,
            )
        } catch (error: Throwable) {
            fail(
                generation,
                AndroidLinkFailureKind.MEDIA_CHANNEL_START_FAILED,
                error,
                code = AndroidLinkFailureCode.RTSP_START_FAILED,
            )
            return
        }
        if (!started) {
            val startupFailure = projectionRuntime.startupFailure()
            fail(
                generation,
                failureKind(
                    startupFailure?.code ?: AndroidLinkFailureCode.RTSP_START_FAILED,
                ),
                startupFailure?.error
                    ?: IllegalStateException("Could not start the wired ICCOA media channel"),
                code = startupFailure?.code ?: AndroidLinkFailureCode.RTSP_START_FAILED,
            )
            return
        }
        val published = synchronized(stateLock) {
            if (
                generation == runGeneration.get() &&
                phase in setOf(Phase.STARTING_CHANNELS, Phase.PREPARING_DISPLAY)
            ) {
                runtimeStarted = true
                phase = Phase.PREPARING_DISPLAY
                true
            } else {
                false
            }
        }
        if (!published) {
            runCatching { projectionRuntime.close() }
            return
        }
        report(generation, AndroidLinkStatus.PreparingDisplay)
        maybeSendForeground(generation)
    }

    private fun maybeSendForeground(generation: Int) {
        val channels = synchronized(stateLock) {
            protocolChannels.takeIf {
                generation == runGeneration.get() &&
                    controlReady &&
                    runtimeStarted &&
                    phase in setOf(Phase.PREPARING_DISPLAY, Phase.RUNNING)
            }
        }
        channels?.sendForeground()
    }

    private fun scheduleTimeout(
        generation: Int,
        expectedPhase: Phase,
        delayMillis: Long,
        action: () -> Unit,
    ) = scheduleTimeout(generation, setOf(expectedPhase), delayMillis, action)

    private fun scheduleTimeout(
        generation: Int,
        expectedPhases: Set<Phase>,
        delayMillis: Long,
        action: () -> Unit,
    ) {
        mainHandler.postDelayed({
            if (isRunInPhase(generation, expectedPhases)) action()
        }, delayMillis)
    }

    private fun fail(
        generation: Int,
        kind: AndroidLinkFailureKind,
        error: Throwable,
        code: AndroidLinkFailureCode = kind.defaultFailureCode(),
        retryable: Boolean = true,
    ) {
        if (closed.get()) return
        val failureContext = synchronized(stateLock) {
            if (
                generation != runGeneration.get() ||
                phase == Phase.FAILED ||
                phase == Phase.CLOSED
            ) {
                null
            }
            else {
                val failedPhase = phase
                phase = Phase.FAILED
                runGeneration.incrementAndGet() to failedPhase
            }
        }
        if (failureContext == null) return
        val (failureGeneration, failedPhase) = failureContext
        val projectionDiagnostics = projectionRuntime.diagnosticDetail()
            ?.takeIf {
                failedPhase in setOf(
                    Phase.STARTING_CHANNELS,
                    Phase.PREPARING_DISPLAY,
                    Phase.RUNNING,
                )
            }
        val detail = buildString {
            append("phase=")
            append(failedPhase.name)
            error.message?.takeIf(String::isNotBlank)?.let {
                append("; ")
                append(it)
            }
            projectionDiagnostics?.takeIf(String::isNotBlank)?.let {
                if (!contains(it)) {
                    append("; ")
                    append(it)
                }
            }
        }
        AndroidLinkUsbTransition.clear(appContext)
        Log.w(
            TAG,
            "ICCOA connection failed code=${code.value} kind=$kind detail=$detail",
            error,
        )
        closeRunResources()
        report(
            failureGeneration,
            AndroidLinkStatus.Failed(
                AndroidLinkFailure(
                    kind = kind,
                    code = code,
                    detail = detail,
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
        runCatching { listener.onProjectionStopped() }
        synchronized(stateLock) {
            firstVideoDataSeen = false
            controlReady = false
            runtimeStarted = false
        }
    }

    private fun currentPhase(): Phase = synchronized(stateLock) { phase }

    private fun isCurrentRun(generation: Int): Boolean =
        !closed.get() && generation == runGeneration.get()

    private fun isRunInPhase(generation: Int, expectedPhase: Phase): Boolean =
        isRunInPhase(generation, setOf(expectedPhase))

    private fun isRunInPhase(generation: Int, expectedPhases: Set<Phase>): Boolean =
        synchronized(stateLock) {
            !closed.get() &&
                generation == runGeneration.get() &&
                phase in expectedPhases
        }

    private fun transition(generation: Int, expectedPhase: Phase, nextPhase: Phase): Boolean =
        transition(generation, setOf(expectedPhase), nextPhase)

    private fun transition(
        generation: Int,
        expectedPhases: Set<Phase>,
        nextPhase: Phase,
    ): Boolean = synchronized(stateLock) {
        if (
            closed.get() ||
            generation != runGeneration.get() ||
            phase !in expectedPhases
        ) {
            false
        } else {
            phase = nextPhase
            true
        }
    }

    private fun report(generation: Int, status: AndroidLinkStatus) {
        mainHandler.post {
            if (isCurrentRun(generation)) reportStatus(status)
        }
    }

    private fun failMappedUsbError(generation: Int, error: Throwable) {
        val accessoryError = error as? AndroidAccessoryException
        fail(
            generation,
            accessoryError?.kind ?: AndroidLinkFailureKind.USB_IO,
            error,
            code = accessoryError?.code ?: AndroidLinkFailureCode.USB_IO_FAILED,
        )
    }

    private fun failureKind(code: AndroidLinkFailureCode): AndroidLinkFailureKind = when (code) {
        AndroidLinkFailureCode.RTSP_CONNECT_FAILED,
        AndroidLinkFailureCode.RTSP_NEGOTIATION_FAILED,
        AndroidLinkFailureCode.RTSP_SETUP_FAILED,
        AndroidLinkFailureCode.RTSP_PLAY_FAILED,
        AndroidLinkFailureCode.MEDIA_FIRST_FRAME_TIMEOUT ->
            AndroidLinkFailureKind.RTSP_TIMEOUT
        AndroidLinkFailureCode.RTP_LISTEN_FAILED,
        AndroidLinkFailureCode.RTP_STREAM_FAILED,
        AndroidLinkFailureCode.RTSP_START_FAILED ->
            AndroidLinkFailureKind.MEDIA_CHANNEL_START_FAILED
        AndroidLinkFailureCode.MEDIA_DECODER_FAILED ->
            AndroidLinkFailureKind.INTERNAL
        else -> AndroidLinkFailureKind.INTERNAL
    }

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
