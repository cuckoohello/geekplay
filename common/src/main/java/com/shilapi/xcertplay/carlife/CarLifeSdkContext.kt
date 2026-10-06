package com.shilapi.xcertplay.carlife

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.IdentityHashMap

internal fun usbPermissionPendingIntentFlags(): Int =
    PendingIntent.FLAG_UPDATE_CURRENT or
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }

/**
 * Adapts the pinned 2022 SDK's USB receiver to current PendingIntent and receiver-export rules.
 */
internal class CarLifeSdkContext(
    base: Context,
    private val onUsbPermissionResult: (Boolean) -> Unit,
) : ContextWrapper(base) {
    private val receiverBridges = IdentityHashMap<BroadcastReceiver, BroadcastReceiver>()
    private val permissionAction = "${base.packageName}.CARLIFE_SDK_USB_PERMISSION"

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
    ): Intent? {
        if (
            receiver == null ||
            filter == null ||
            !filter.hasAction(UsbManager.ACTION_USB_DEVICE_ATTACHED) ||
            !filter.hasAction(SDK_PERMISSION_ACTION)
        ) {
            return registerReceiverCompat(receiver, filter)
        }
        val bridge = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        val device = intent.usbDevice() ?: return
                        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
                        if (manager.hasPermission(device)) {
                            receiver.onReceive(this@CarLifeSdkContext, intent)
                        } else {
                            manager.requestPermission(device, permissionPendingIntent())
                        }
                    }
                    permissionAction -> {
                        val device = intent.usbDevice() ?: return
                        val granted = intent.getBooleanExtra(
                            UsbManager.EXTRA_PERMISSION_GRANTED,
                            false,
                        )
                        onUsbPermissionResult(granted)
                        val forwarded = Intent(SDK_PERMISSION_ACTION)
                            .putExtra(UsbManager.EXTRA_DEVICE, device)
                            .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, granted)
                        receiver.onReceive(this@CarLifeSdkContext, forwarded)
                    }
                    else -> receiver.onReceive(this@CarLifeSdkContext, intent)
                }
            }
        }
        synchronized(receiverBridges) {
            receiverBridges[receiver] = bridge
        }
        val bridgeFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        return registerReceiverCompat(bridge, bridgeFilter)
    }

    override fun unregisterReceiver(receiver: BroadcastReceiver) {
        val registered = synchronized(receiverBridges) {
            receiverBridges.remove(receiver)
        } ?: receiver
        baseContext.unregisterReceiver(registered)
    }

    private fun registerReceiverCompat(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
    ): Intent? {
        if (filter == null) return null
        return ContextCompat.registerReceiver(
            baseContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun permissionPendingIntent(): PendingIntent {
        return PendingIntent.getBroadcast(
            baseContext,
            SDK_PERMISSION_REQUEST_CODE,
            Intent(permissionAction).setPackage(packageName),
            usbPermissionPendingIntentFlags(),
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
        private const val SDK_PERMISSION_ACTION =
            "com.baidu.carlifevehicle.connect.USB_PERMISSION"
        private const val SDK_PERMISSION_REQUEST_CODE = 0x434c
    }
}
