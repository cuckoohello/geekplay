package com.geekplay

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle

/**
 * Manifest-only USB entry point. Unsupported attachments finish without presenting UI.
 */
class UsbProjectionRouterActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        route(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent)
        finish()
    }

    private fun route(source: Intent) {
        if (source.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        val device = source.usbDevice() ?: return
        val app = application as ProjectionHostApplication
        val projection = app.settingsStore.load().product.projection
        val target =
            ProjectionDestinationResolver.usb(
                projection = projection,
                device = HostUsbDeviceIdentity(
                    vendorId = device.vendorId,
                    productId = device.productId,
                    interfaces = (0 until device.interfaceCount).map { index ->
                        val usbInterface = device.getInterface(index)
                        HostUsbInterfaceIdentity(
                            classCode = usbInterface.interfaceClass,
                            subclassCode = usbInterface.interfaceSubclass,
                            protocolCode = usbInterface.interfaceProtocol,
                        )
                    },
                ),
                registrations = app.protocolRegistrations,
            ) ?: return
        if (app.protocolRegistrations.registration(target.methodKey.protocol) == null) return
        startActivity(
            Intent(source)
                .setClass(this, ProjectionHostActivity::class.java)
                .putProjectionLaunchTarget(target)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }
}

internal fun Intent.usbDevice(): UsbDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }
