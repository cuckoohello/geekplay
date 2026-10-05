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
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UsbProjectionRouterActivityTest {
    @Before
    @After
    fun resetWiredMode() {
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("xcertplay_airplay", 0)
            .edit()
            .remove("wired_enabled")
            .remove("wired_projection_mode")
            .commit()
    }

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
    fun wiredModeMatrixFiltersDisallowedTargets() {
        assertNull(destination(UsbProjectionTarget.ICCOA_CARLINK, WiredProjectionMode.CARPLAY_ONLY))
        assertNull(destination(UsbProjectionTarget.CARPLAY, WiredProjectionMode.ICCOA_ONLY))
        assertEquals(
            CarPlayHostActivity::class.java,
            destination(UsbProjectionTarget.CARPLAY, WiredProjectionMode.BOTH),
        )
        assertEquals(
            AndroidLinkHostActivity::class.java,
            destination(UsbProjectionTarget.ICCOA_CARLINK, WiredProjectionMode.BOTH),
        )
        assertNull(
            UsbProjectionRouterActivity.destinationFor(
                UsbProjectionTarget.CARPLAY,
                WiredProjectionMode.BOTH,
                wiredEnabled = false,
            ),
        )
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

    @Test
    fun carPlayOnlyModeSilentlyIgnoresAndroidAttach() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.CARPLAY_ONLY,
        )
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
        ).create().get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    private fun destination(
        target: UsbProjectionTarget,
        mode: WiredProjectionMode = WiredProjectionMode.BOTH,
    ): Class<out Activity>? =
        UsbProjectionRouterActivity.destinationFor(target, mode)

    private fun usbAttachIntent(vendorId: Int, productId: Int): Intent {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "test-usb")
        ReflectionHelpers.setField(device, "mVendorId", vendorId)
        ReflectionHelpers.setField(device, "mProductId", productId)
        return Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            .putExtra(UsbManager.EXTRA_DEVICE, device)
    }
}
