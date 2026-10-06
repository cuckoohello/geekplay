package com.shilapi.xcertplay

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import com.shilapi.xcertplay.androidlink.AndroidLinkUsbTransition
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget

/**
 * Manifest entry point for supported projection devices.
 *
 * It intentionally has no UI. Unsupported or malformed USB intents are finished without a
 * notification, dialog, toast, or foreground activity.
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
        val mode = AirPlayPersistence.loadWiredProjectionMode(this)
        val target = UsbProjectionDeviceClassifier.classifyAttachment(
            device = device,
            routingMode = mode.routingMode(),
            expectedAccessoryTarget = when {
                CarLifeUsbTransition.isExpected(this) -> UsbProjectionTarget.CARLIFE
                AndroidLinkUsbTransition.isExpected(this) ->
                    UsbProjectionTarget.ICCOA_CARLINK
                else -> UsbProjectionTarget.NONE
            },
        )
        val destination = destinationFor(
            target = target,
            mode = mode,
            wiredEnabled = AirPlayPersistence.loadWiredEnabled(this),
        ) ?: return
        startActivity(
            Intent(source)
                .setClass(this, destination)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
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
        internal fun destinationFor(
            target: UsbProjectionTarget,
            mode: WiredProjectionMode = WiredProjectionMode.BOTH,
            wiredEnabled: Boolean = true,
        ): Class<out Activity>? =
            if (!wiredEnabled || !mode.allows(target)) {
                null
            } else {
                when (target) {
                    UsbProjectionTarget.CARPLAY -> CarPlayHostActivity::class.java
                    UsbProjectionTarget.ICCOA_CARLINK -> AndroidLinkHostActivity::class.java
                    UsbProjectionTarget.CARLIFE -> CarLifeHostActivity::class.java
                    UsbProjectionTarget.NONE -> null
                }
            }
    }
}
