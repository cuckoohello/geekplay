package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import java.util.concurrent.atomic.AtomicBoolean

internal class CarLifeController(
    private val activity: Activity,
    initialDevice: UsbDevice,
    private val reportStatus: (CarLifeStatus) -> Unit,
    private val onProjectionView: (View?) -> Unit,
    private val sessionFactory: CarLifeSdkSessionFactory = ReflectiveCarLifeSdkSessionFactory,
) : CarLifeConnectionController {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val usbManager = activity.getSystemService(Context.USB_SERVICE) as UsbManager
    private val permissionAction = "${activity.packageName}.CARLIFE_USB_PERMISSION"
    private val closed = AtomicBoolean(false)
    private var generation = 0
    private var selectedDevice: UsbDevice? = initialDevice
    private var session: CarLifeSdkSession? = null
    private var attached = false
    private var established = false
    private var running = false
    private var physicalDetach = false
    private var awaitingAccessoryReenumeration = false
    private var status: CarLifeStatus = CarLifeStatus.IdentifyingDevice
    private var receiverRegistered = false

    private val attemptTimeout = Runnable {
        if (closed.get() || status is CarLifeStatus.Failed || running) return@Runnable
        val device = selectedDevice
        val failure = when {
            device == null -> CarLifeFailureKind.DEVICE_DETACHED
            awaitingAccessoryReenumeration && !attached ->
                CarLifeFailureKind.AOA_SWITCH_TIMEOUT
            !attached && !usbManager.hasPermission(device) ->
                CarLifeFailureKind.USB_PERMISSION_DENIED
            !attached && !UsbProjectionDeviceClassifier.isAccessoryMode(
                device.vendorId,
                device.productId,
            ) -> CarLifeFailureKind.AOA_SWITCH_TIMEOUT
            !attached -> CarLifeFailureKind.AOA_UNSUPPORTED
            !established -> CarLifeFailureKind.PROTOCOL_TIMEOUT
            else -> CarLifeFailureKind.MEDIA_START_FAILED
        }
        fail(failure, "CarLife connection timed out at ${status.javaClass.simpleName}")
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = intent.usbDevice() ?: return
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> onUsbAttached(device)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> onUsbDetached(device)
                permissionAction -> {
                    if (
                        intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    ) {
                        selectedDevice = device
                        if (
                            session == null &&
                            status is CarLifeStatus.RequestingUsbPermission
                        ) {
                            startSdkAttempt(device, generation)
                        }
                    } else {
                        fail(
                            CarLifeFailureKind.USB_PERMISSION_DENIED,
                            "CarLife USB permission was denied",
                        )
                    }
                }
            }
        }
    }

    init {
        registerUsbReceiver()
        updateStatus(CarLifeStatus.IdentifyingDevice)
        mainHandler.post { beginAttempt(initialDevice) }
    }

    override fun retry() {
        if (closed.get()) return
        val candidate = findAttachedCandidate()
        if (candidate == null) {
            fail(
                CarLifeFailureKind.DEVICE_DETACHED,
                "No CarLife USB candidate is attached",
            )
            return
        }
        beginAttempt(candidate)
    }

    override fun onResume() {
        session?.onResume()
    }

    override fun onPause() {
        session?.onPause()
    }

    override fun onUsbAttached(device: UsbDevice) {
        if (closed.get() || !isCarLifeCandidate(device)) return
        selectedDevice = device
        physicalDetach = false
        if (UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
            awaitingAccessoryReenumeration = false
            CarLifeUsbTransition.clear(activity)
        }
        if (status is CarLifeStatus.Failed) beginAttempt(device)
    }

    fun onUsbDetached(device: UsbDevice) {
        if (closed.get() || !isSelectedDevice(device)) return
        if (
            !attached &&
            !UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)
        ) {
            awaitingAccessoryReenumeration = true
            physicalDetach = false
            updateStatus(CarLifeStatus.SwitchingUsbMode)
            scheduleTimeout(INITIAL_CONNECTION_TIMEOUT_MILLIS)
            return
        }
        physicalDetach = true
        selectedDevice = null
        fail(CarLifeFailureKind.DEVICE_DETACHED, "CarLife USB device detached")
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        generation++
        clearTimeout()
        unregisterUsbReceiver()
        closeSession()
        CarLifeUsbTransition.clear(activity)
    }

    private fun beginAttempt(device: UsbDevice) {
        if (closed.get()) return
        generation++
        val attemptGeneration = generation
        clearTimeout()
        closeSession()
        selectedDevice = device
        attached = false
        established = false
        running = false
        physicalDetach = false
        awaitingAccessoryReenumeration = false
        if (!usbManager.hasPermission(device)) {
            updateStatus(CarLifeStatus.RequestingUsbPermission)
            try {
                usbManager.requestPermission(device, permissionPendingIntent())
                scheduleTimeout(INITIAL_CONNECTION_TIMEOUT_MILLIS)
            } catch (error: Throwable) {
                fail(
                    CarLifeFailureKind.USB_PERMISSION_DENIED,
                    error.message ?: error.javaClass.simpleName,
                )
            }
            return
        }
        startSdkAttempt(device, attemptGeneration)
    }

    private fun startSdkAttempt(device: UsbDevice, attemptGeneration: Int) {
        if (closed.get() || generation != attemptGeneration) return
        if (!UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId)) {
            CarLifeUsbTransition.markExpected(activity)
        }
        updateStatus(CarLifeStatus.LoadingSdk)

        try {
            val nextSession = sessionFactory.create(
                activity,
                CarLifeTransport.USB_AOA,
                listenerFor(attemptGeneration),
            )
            if (closed.get() || generation != attemptGeneration) {
                nextSession.close()
                return
            }
            session = nextSession
            onProjectionView(nextSession.projectionView)
            updatePreAttachStatus(device)
            nextSession.start()
            scheduleTimeout(INITIAL_CONNECTION_TIMEOUT_MILLIS)
        } catch (error: CarLifeSdkException) {
            fail(error.failureKind, error.message)
        } catch (error: Throwable) {
            fail(
                CarLifeFailureKind.SDK_LOAD,
                "CarLife SDK initialization failed: ${error.javaClass.simpleName}",
            )
        }
    }

    private fun listenerFor(attemptGeneration: Int): CarLifeSdkListener =
        object : CarLifeSdkListener {
            override fun onAttached() = dispatch(attemptGeneration) {
                attached = true
                awaitingAccessoryReenumeration = false
                CarLifeUsbTransition.clear(activity)
                updateStatus(CarLifeStatus.NegotiatingProtocol(0))
                scheduleTimeout(PROTOCOL_TIMEOUT_MILLIS)
            }

            override fun onReattached() = onAttached()

            override fun onProgress(progressPercent: Int) = dispatch(attemptGeneration) {
                when {
                    progressPercent >= 70 -> {
                        established = true
                        updateStatus(CarLifeStatus.PreparingDisplay)
                        scheduleTimeout(MEDIA_TIMEOUT_MILLIS)
                    }
                    progressPercent >= 30 -> {
                        updateStatus(CarLifeStatus.Authenticating)
                        scheduleTimeout(PROTOCOL_TIMEOUT_MILLIS)
                    }
                    else -> updateStatus(
                        CarLifeStatus.NegotiatingProtocol(progressPercent.coerceIn(0, 100)),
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
                    physicalDetach -> CarLifeFailureKind.DEVICE_DETACHED
                    established -> CarLifeFailureKind.HEARTBEAT_TIMEOUT
                    attached -> CarLifeFailureKind.PROTOCOL_TIMEOUT
                    else -> CarLifeFailureKind.DEVICE_DETACHED
                }
                fail(failure, "CarLife SDK reported a detached connection")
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

            override fun onConnectException(exceptionType: Int) = dispatch(attemptGeneration) {
                val kind = when (exceptionType) {
                    1 -> CarLifeFailureKind.PHONE_UNSUPPORTED
                    2, 3 -> CarLifeFailureKind.SCREEN_PERMISSION_REQUIRED
                    else -> CarLifeFailureKind.INTERNAL
                }
                fail(kind, "CarLife phone exception type=$exceptionType")
            }

            override fun onUsbPermissionResult(granted: Boolean) =
                dispatch(attemptGeneration) {
                    if (granted) {
                        updateStatus(CarLifeStatus.SwitchingUsbMode)
                        scheduleTimeout(INITIAL_CONNECTION_TIMEOUT_MILLIS)
                    } else {
                        fail(
                            CarLifeFailureKind.USB_PERMISSION_DENIED,
                            "USB permission for the CarLife accessory was denied",
                        )
                    }
                }

            override fun onRuntimeFailure(error: Throwable) = dispatch(attemptGeneration) {
                fail(runtimeFailureKind(error), error.message ?: error.javaClass.simpleName)
            }
        }

    private fun updatePreAttachStatus(device: UsbDevice) {
        when {
            !usbManager.hasPermission(device) ->
                updateStatus(CarLifeStatus.RequestingUsbPermission)
            UsbProjectionDeviceClassifier.isAccessoryMode(device.vendorId, device.productId) ->
                updateStatus(CarLifeStatus.NegotiatingProtocol(0))
            else -> {
                awaitingAccessoryReenumeration = true
                updateStatus(CarLifeStatus.SwitchingUsbMode)
            }
        }
    }

    private fun runtimeFailureKind(error: Throwable): CarLifeFailureKind {
        if (error is CarLifeSdkException) return error.failureKind
        val message = error.message.orEmpty()
        return when {
            error is SecurityException && selectedDevice?.let(usbManager::hasPermission) == false ->
                CarLifeFailureKind.USB_PERMISSION_DENIED
            message.contains("permission", ignoreCase = true) ->
                CarLifeFailureKind.USB_PERMISSION_DENIED
            message.contains("accessory", ignoreCase = true) ||
                message.contains("AOA", ignoreCase = true) ->
                CarLifeFailureKind.AOA_UNSUPPORTED
            message.contains("MediaCodec", ignoreCase = true) ||
                message.contains("AudioTrack", ignoreCase = true) ||
                message.contains("decoder", ignoreCase = true) ->
                CarLifeFailureKind.MEDIA_START_FAILED
            else -> CarLifeFailureKind.INTERNAL
        }
    }

    private fun fail(kind: CarLifeFailureKind, detail: String?) {
        if (closed.get()) return
        generation++
        clearTimeout()
        running = false
        CarLifeUsbTransition.clear(activity)
        updateStatus(CarLifeStatus.Failed(CarLifeFailure(kind, detail)))
        closeSession()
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

    private fun dispatch(attemptGeneration: Int, action: () -> Unit) {
        mainHandler.post {
            if (!closed.get() && generation == attemptGeneration) action()
        }
    }

    private fun closeSession() {
        onProjectionView(null)
        runCatching { session?.close() }
        session = null
    }

    private fun findAttachedCandidate(): UsbDevice? =
        usbManager.deviceList.values.firstOrNull(::isCarLifeCandidate)

    private fun isCarLifeCandidate(device: UsbDevice): Boolean =
        UsbProjectionDeviceClassifier.classifyAttachment(
            device = device,
            routingMode = AirPlayPersistence.loadWiredProjectionMode(activity).routingMode(),
        ) == UsbProjectionTarget.CARLIFE

    private fun isSelectedDevice(device: UsbDevice): Boolean {
        val selected = selectedDevice ?: return false
        return selected.deviceId == device.deviceId ||
            (
                selected.vendorId == device.vendorId &&
                    selected.productId == device.productId
                )
    }

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        ContextCompat.registerReceiver(
            activity,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterUsbReceiver() {
        if (!receiverRegistered) return
        runCatching { activity.unregisterReceiver(usbReceiver) }
        receiverRegistered = false
    }

    private fun permissionPendingIntent(): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else {
                0
            }
        return PendingIntent.getBroadcast(
            activity,
            PERMISSION_REQUEST_CODE,
            Intent(permissionAction).setPackage(activity.packageName),
            flags,
        )
    }

    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    companion object {
        internal const val INITIAL_CONNECTION_TIMEOUT_MILLIS = 30_000L
        internal const val PROTOCOL_TIMEOUT_MILLIS = 20_000L
        internal const val MEDIA_TIMEOUT_MILLIS = 15_000L
        private const val PERMISSION_REQUEST_CODE = 0x434c
    }
}
