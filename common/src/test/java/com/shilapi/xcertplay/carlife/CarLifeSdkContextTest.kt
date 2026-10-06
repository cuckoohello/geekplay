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
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33])
@LooperMode(LooperMode.Mode.PAUSED)
class CarLifeSdkContextTest {
    @Test
    fun permissionResultIsForwardedUsingTheLegacySdkAction() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val permissionResults = mutableListOf<Boolean>()
        val sdkContext = CarLifeSdkContext(
            activity.applicationContext,
            permissionResults::add,
        )
        val receivedActions = mutableListOf<String?>()
        val sdkReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                receivedActions += intent.action
            }
        }
        sdkContext.registerReceiver(
            sdkReceiver,
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(LEGACY_SDK_PERMISSION_ACTION)
            },
        )
        val device = usbDevice()

        activity.sendBroadcast(
            Intent("${activity.packageName}.CARLIFE_SDK_USB_PERMISSION")
                .setPackage(activity.packageName)
                .putExtra(UsbManager.EXTRA_DEVICE, device)
                .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, true),
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(LEGACY_SDK_PERMISSION_ACTION), receivedActions)
        assertEquals(listOf(true), permissionResults)
        sdkContext.unregisterReceiver(sdkReceiver)
        activity.finish()
    }

    @Test
    fun permissionPendingIntentAllowsUsbManagerToFillResultExtras() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val sdkContext = CarLifeSdkContext(activity.applicationContext) {}
        val pendingIntent = ReflectionHelpers.callInstanceMethod<PendingIntent>(
            sdkContext,
            "permissionPendingIntent",
        )
        val flags = shadowOf(pendingIntent).flags

        assertTrue(flags and PendingIntent.FLAG_UPDATE_CURRENT != 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            assertTrue(flags and PendingIntent.FLAG_MUTABLE != 0)
        } else {
            assertEquals(0, flags and PendingIntent.FLAG_MUTABLE)
        }
        assertEquals(0, flags and PendingIntent.FLAG_IMMUTABLE)
        activity.finish()
    }

    private fun usbDevice(): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { usb ->
            ReflectionHelpers.setField(usb, "mName", "test-usb")
            ReflectionHelpers.setField(usb, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(usb, "mProductId", 0x2d00)
        }

    companion object {
        private const val LEGACY_SDK_PERMISSION_ACTION =
            "com.baidu.carlifevehicle.connect.USB_PERMISSION"
    }
}
