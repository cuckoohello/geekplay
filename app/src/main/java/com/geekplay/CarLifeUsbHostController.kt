package com.geekplay

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeWiredTransport
import java.io.Closeable
import java.util.concurrent.Executor

internal interface CarLifeUsbHostObserver {
    fun onDeviceReady(device: UsbDevice)
    fun onPermissionRequested()
    fun onPermissionDenied()
    fun onSwitchingToAccessory()
    fun onWaitingForAccessory()
    fun onDetached(transitionExpected: Boolean)
    fun onFailure(failure: CarLifeFailure)
}

/**
 * Owns only the Android USB/AOA lifecycle for CarLife.
 *
 * Session ownership, startup policy, rendering and protocol switching remain in the coordinator.
 */
internal class CarLifeUsbHostController(
    private val context: Context,
    private val mainHandler: Handler,
    private val worker: Executor,
    private val observer: CarLifeUsbHostObserver,
    private val isCancelled: () -> Boolean,
    private val transitionTimeoutMillis: Long = DEFAULT_TRANSITION_TIMEOUT_MILLIS,
) : Closeable {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val permissionAction = "${appContext.packageName}.CARLIFE_USB_PERMISSION"
    private var currentDevice: UsbDevice? = null
    private var preparingAccessory = false
    private var waitingForAccessory = false
    private var registered = false
    private var closed = false

    private val transitionTimeout = Runnable {
        if (!waitingForAccessory || cancelled()) return@Runnable
        waitingForAccessory = false
        currentDevice = null
        CarLifeWiredTransport.clearAccessoryTransition(appContext)
        observer.onFailure(
            CarLifeFailure(
                CarLifeFailureKind.AOA_SWITCH_TIMEOUT,
                "Android phone did not re-enumerate in accessory mode",
            ),
        )
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                permissionAction -> {
                    preparingAccessory = false
                    val granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED,
                        false,
                    )
                    if (!granted) {
                        observer.onPermissionDenied()
                        return
                    }
                    val device = intent.usbDevice() ?: currentDevice
                    if (device != null) {
                        currentDevice = device
                        prepare(device)
                    } else {
                        // Some Android versions do not attach EXTRA_DEVICE to the permission
                        // broadcast. Re-scan the live device list instead of dropping the grant.
                        prepareCurrent()
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED ->
                    intent.usbDevice()?.let(::attach)
                UsbManager.ACTION_USB_DEVICE_DETACHED ->
                    intent.usbDevice()?.let(::detach)
            }
        }
    }

    fun register() {
        if (registered || closed) return
        val filter = IntentFilter().apply {
            addAction(permissionAction)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        registered = true
    }

    fun attach(device: UsbDevice?) {
        if (device == null || cancelled() || !CarLifeWiredTransport.isPotentialPhone(device)) return
        currentDevice = device
        prepare(device)
    }

    fun prepareCurrent() {
        if (cancelled()) return
        (currentDevice ?: findAttachedDevice())?.let(::attach)
    }

    fun readyDevice(): UsbDevice? =
        currentDevice?.takeIf(CarLifeWiredTransport::isAccessory)

    fun clearTransitionTimeout() {
        waitingForAccessory = false
        mainHandler.removeCallbacks(transitionTimeout)
    }

    private fun detach(device: UsbDevice) {
        if (currentDevice?.deviceName != device.deviceName) return
        currentDevice = null
        preparingAccessory = false
        val transitionExpected = CarLifeWiredTransport.isAccessoryTransitionExpected(appContext)
        observer.onDetached(transitionExpected)
    }

    private fun findAttachedDevice(): UsbDevice? {
        val candidates = usbManager.deviceList.values
            .filter(CarLifeWiredTransport::isPotentialPhone)
        return candidates.firstOrNull(CarLifeWiredTransport::isAccessory)
            ?: candidates.firstOrNull()
    }

    private fun prepare(device: UsbDevice) {
        if (cancelled() || preparingAccessory) return
        if (!usbManager.hasPermission(device)) {
            observer.onPermissionRequested()
            usbManager.requestPermission(
                device,
                PendingIntent.getBroadcast(
                    appContext,
                    USB_PERMISSION_REQUEST_CODE,
                    Intent(permissionAction).setPackage(appContext.packageName),
                    usbPermissionPendingIntentFlags(Build.VERSION.SDK_INT),
                ),
            )
            return
        }
        if (CarLifeWiredTransport.isAccessory(device)) {
            clearTransitionTimeout()
            CarLifeWiredTransport.clearAccessoryTransition(appContext)
            observer.onDeviceReady(device)
            return
        }

        preparingAccessory = true
        observer.onSwitchingToAccessory()
        worker.execute {
            val failure = runCatching {
                CarLifeWiredTransport.prepareAccessory(appContext, device)
            }.exceptionOrNull()
            mainHandler.post {
                preparingAccessory = false
                if (cancelled()) return@post
                if (failure == null) {
                    waitingForAccessory = true
                    mainHandler.removeCallbacks(transitionTimeout)
                    mainHandler.postDelayed(transitionTimeout, transitionTimeoutMillis)
                    observer.onWaitingForAccessory()
                } else {
                    observer.onFailure(failure.toCarLifeFailure())
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        clearTransitionTimeout()
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
    }

    private fun cancelled(): Boolean = closed || isCancelled()

    private fun Throwable.toCarLifeFailure(): CarLifeFailure =
        if (this is CarLifeConnectionException) {
            CarLifeFailure(
                kind = failureKind,
                detail = message,
                wirelessBackend = wirelessBackend,
            )
        } else {
            CarLifeFailure(CarLifeFailureKind.INTERNAL, message)
        }

    private companion object {
        const val USB_PERMISSION_REQUEST_CODE = 417
        const val DEFAULT_TRANSITION_TIMEOUT_MILLIS = 30_000L
    }
}

internal fun usbPermissionPendingIntentFlags(sdkInt: Int): Int =
    PendingIntent.FLAG_UPDATE_CURRENT or
        if (sdkInt >= Build.VERSION_CODES.S) {
            // UsbManager fills EXTRA_DEVICE and EXTRA_PERMISSION_GRANTED into this broadcast.
            // An immutable PendingIntent prevents those extras from being delivered.
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
