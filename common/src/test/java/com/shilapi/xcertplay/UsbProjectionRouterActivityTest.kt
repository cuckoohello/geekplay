package com.shilapi.xcertplay

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.shilapi.xcertplay.transport.UsbProjectionDeviceClassifier
import com.shilapi.xcertplay.transport.UsbProjectionTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UsbProjectionRouterActivityTest {
    @Test
    fun routesAppleToExistingCarPlayHost() {
        assertEquals(
            CarPlayHostActivity::class.java,
            destination(UsbProjectionTarget.CARPLAY),
        )
    }

    @Test
    fun routesKnownAndroidVendorToAndroidLinkHost() {
        assertEquals(
            AndroidLinkHostActivity::class.java,
            destination(UsbProjectionTarget.ICCOA_CARLINK),
        )
    }

    @Test
    fun unknownDeviceHasNoDestination() {
        assertNull(destination(UsbProjectionTarget.NONE))
    }

    @Test
    fun unknownAttachFinishesWithoutLaunchingAnyScreen() {
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(0x1234, 0xabcd),
        ).create().get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun androidAttachLaunchesOnlyAndroidLinkScreen() {
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
        ).create().get()

        val launched = shadowOf(activity).nextStartedActivity
        assertEquals(
            AndroidLinkHostActivity::class.java.name,
            launched.component?.className,
        )
    }

    private fun destination(target: UsbProjectionTarget): Class<out Activity>? =
        UsbProjectionRouterActivity.destinationFor(target)

    private fun usbAttachIntent(vendorId: Int, productId: Int): Intent {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "test-usb")
        ReflectionHelpers.setField(device, "mVendorId", vendorId)
        ReflectionHelpers.setField(device, "mProductId", productId)
        return Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            .putExtra(UsbManager.EXTRA_DEVICE, device)
    }
}
