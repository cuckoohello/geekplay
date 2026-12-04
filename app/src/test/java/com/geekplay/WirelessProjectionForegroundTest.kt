package com.geekplay

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowPausedLooper
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
class WirelessProjectionForegroundTest {
    @Test fun firstOpenAutoStartsButManualDisconnectSurvivesHomeAndLauncherReturns() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        rememberPairedIphone(app)
        val launch = homeIntent(app)
        val activity = Robolectric.buildActivity(ProjectionHostActivity::class.java, launch).setup()
        try {
            assertWirelessAutoStart(app)
            app.projectionApplication.disconnectByUser()
            assertTrue(app.projectionApplication.userDisconnected)

            activity.pause().stop().restart().start().resume()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(app.projectionApplication.userDisconnected)
            assertEquals(null, shadowOf(app).nextStartedActivity)

            activity.pause().newIntent(launch).resume()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(app.projectionApplication.userDisconnected)
            assertEquals(null, shadowOf(app).nextStartedActivity)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun returningToTheStoppedHomeWithoutANewIntentStartsRecordedCarPlay() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val launch = homeIntent(app)
        val activity = Robolectric.buildActivity(ProjectionHostActivity::class.java, launch).setup()
        try {
            activity.pause().stop()
            rememberPairedIphone(app)
            activity.restart().start().resume()
            assertWirelessAutoStart(app)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun restoringTheSavedHomeWithoutANewIntentStartsRecordedCarPlay() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val launch = homeIntent(app)
        val savedState = Bundle()
        Robolectric.buildActivity(ProjectionHostActivity::class.java, launch).setup()
            .pause().saveInstanceState(savedState).stop().destroy()
        rememberPairedIphone(app)

        val restored = Robolectric.buildActivity(ProjectionHostActivity::class.java, launch).setup(savedState)
        try {
            assertWirelessAutoStart(app)
        } finally {
            restored.pause().stop().destroy()
        }
    }

    @Test fun failedUsbStartDoesNotBlockAnIncomingWirelessCarPlayRequest() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val accessory = Shadow.newInstanceOf(UsbDevice::class.java).apply {
            ReflectionHelpers.setField(this, "mName", "test-accessory")
            ReflectionHelpers.setField(this, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(this, "mProductId", 0x2d00)
            ReflectionHelpers.setField(this, "mConfigurations", emptyArray<UsbConfiguration>())
        }
        shadowOf(app.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(accessory, false)
        val launch = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, accessory)
            .putProjectionLaunchTarget(ProjectionLaunchTarget(CarLifeConnectionMethods.USB, ProjectionLaunchTrigger.USB_ATTACH))
        val activity = Robolectric.buildActivity(ProjectionHostActivity::class.java, launch).setup()
        try {
            assertTrue(activity.get().hostStore.connectionPending)
            app.sendBroadcast(
                Intent("${app.packageName}.CARLIFE_USB_PERMISSION")
                    .setPackage(app.packageName)
                    .putExtra(UsbManager.EXTRA_DEVICE, accessory)
                    .putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false),
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(activity.get().hostStore.connectionPending)

            val target = ProjectionLaunchTarget(CarPlayConnectionMethods.WIRELESS, ProjectionLaunchTrigger.WIRELESS_AUTO_START)
            activity.newIntent(Intent(app, ProjectionHostActivity::class.java).putProjectionLaunchTarget(target))
            assertEquals(target, activity.get().intent.projectionLaunchTarget())
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun homeIntent(app: ProjectionHostApplication): Intent =
        Intent(app, ProjectionHostActivity::class.java).putProjectionLaunchTarget(
            ProjectionLaunchTarget(CarPlayConnectionMethods.WIRELESS, ProjectionLaunchTrigger.USER_OPEN),
        )

    private fun rememberPairedIphone(app: ProjectionHostApplication) {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        val address = "AA:BB:CC:DD:EE:01"
        val bluetooth = app.getSystemService(BluetoothManager::class.java).adapter
        val phone = bluetooth.getRemoteDevice(address)
        val parcel = Parcel.obtain()
        val phoneClass = try {
            parcel.writeInt(BluetoothClass.Device.PHONE_SMART)
            parcel.setDataPosition(0)
            BluetoothClass.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
        shadowOf(phone).setBluetoothClass(phoneClass)
        shadowOf(phone).setBondState(BluetoothDevice.BOND_BONDED)
        shadowOf(bluetooth).setEnabled(true)
        shadowOf(bluetooth).setBondedDevices(setOf(phone))
        // This paired-only fixture has no HFP/A2DP profile services to bind to.
        shadowOf(bluetooth).setProfileProxy(BluetoothProfile.HEADSET, null)
        shadowOf(bluetooth).setProfileProxy(BluetoothProfile.A2DP, null)
        app.wirelessAutoConnectDevices.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, address, "Known iPhone")
    }

    private fun assertWirelessAutoStart(app: ProjectionHostApplication) {
        val expected = ProjectionLaunchTarget(CarPlayConnectionMethods.WIRELESS, ProjectionLaunchTrigger.WIRELESS_AUTO_START)
        val main = shadowOf(Looper.getMainLooper()) as ShadowPausedLooper
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
        var target: ProjectionLaunchTarget? = null
        while (target == null && System.nanoTime() < deadline) {
            main.poll(50)
            main.idle()
            target = shadowOf(app).nextStartedActivity?.projectionLaunchTarget()
        }
        assertEquals(expected, target)
    }
}
