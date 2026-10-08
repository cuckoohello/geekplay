package com.shilapi.xcertplay

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.shilapi.xcertplay.carlife.CarLifeUsbTransition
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
            .remove("projection_protocol_mode")
            .remove("wired_enabled")
            .remove("wired_projection_mode")
            .commit()
        CarLifeUsbTransition.clear(RuntimeEnvironment.getApplication())
    }

    @Test
    fun routesAppleToExistingCarPlayHost() {
        assertEquals(
            CarPlayHostActivity::class.java,
            destination(UsbProjectionTarget.CARPLAY),
        )
    }

    @Test
    fun routesCarLifeTargetToCarLifeHost() {
        assertEquals(
            CarLifeHostActivity::class.java,
            destination(UsbProjectionTarget.CARLIFE),
        )
    }

    @Test
    fun unknownDeviceHasNoDestination() {
        assertNull(destination(UsbProjectionTarget.NONE))
    }

    @Test
    fun wiredModeMatrixFiltersDisallowedTargets() {
        assertNull(destination(UsbProjectionTarget.CARPLAY, WiredProjectionMode.CARLIFE_ONLY))
        assertEquals(
            CarPlayHostActivity::class.java,
            destination(UsbProjectionTarget.CARPLAY, WiredProjectionMode.BOTH),
        )
        assertEquals(
            CarLifeHostActivity::class.java,
            destination(UsbProjectionTarget.CARLIFE, WiredProjectionMode.BOTH),
        )
        assertEquals(
            CarLifeHostActivity::class.java,
            destination(UsbProjectionTarget.CARLIFE, WiredProjectionMode.CARLIFE_ONLY),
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
    fun androidAttachLaunchesCarLifeScreen() {
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
        ).create().get()

        val launched = shadowOf(activity).nextStartedActivity
        assertEquals(
            CarLifeHostActivity::class.java.name,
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

    @Test
    fun globalCarPlayOnlyModeOverridesAutoUsbRouting() {
        AirPlayPersistence.saveProjectionProtocolMode(
            RuntimeEnvironment.getApplication(),
            ProjectionProtocolMode.CARPLAY_ONLY,
        )
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(UsbProjectionDeviceClassifier.OPPO_VENDOR_ID, 0xff96),
        ).create().get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun autoModeRoutesHuaweiToCarLife() {
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(UsbProjectionDeviceClassifier.HUAWEI_VENDOR_ID, 0x103a),
        ).create().get()

        assertEquals(
            CarLifeHostActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
    }

    @Test
    fun carLifeOnlyRoutesUnknownNonAppleDeviceToCarLife() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.CARLIFE_ONLY,
        )
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(0x1234, 0xabcd),
        ).create().get()

        assertEquals(
            CarLifeHostActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
    }

    @Test
    fun carLifeOnlySilentlyIgnoresApple() {
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.CARLIFE_ONLY,
        )
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(0x05ac, 0x12a8),
        ).create().get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun globalCarLifeOnlyModeOverridesAutoUsbRouting() {
        AirPlayPersistence.saveProjectionProtocolMode(
            RuntimeEnvironment.getApplication(),
            ProjectionProtocolMode.CARLIFE_ONLY,
        )
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(0x05ac, 0x12a8),
        ).create().get()

        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun expectedCarLifeAoaReenumerationReturnsToCarLifeInAutoMode() {
        CarLifeUsbTransition.markExpected(RuntimeEnvironment.getApplication())
        val activity = Robolectric.buildActivity(
            UsbProjectionRouterActivity::class.java,
            usbAttachIntent(
                UsbProjectionDeviceClassifier.GOOGLE_VENDOR_ID,
                UsbProjectionDeviceClassifier.AOA_ACCESSORY_PRODUCT_ID,
            ),
        ).create().get()

        assertEquals(
            CarLifeHostActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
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
