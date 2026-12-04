package com.geekplay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.Switch
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.ui.host.HostUiCallbacks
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
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class, qualifiers = "w1920dp-h720dp-land-mdpi")
class ConnectionRetryRegressionTest {
    @Test
    fun disablingCarPlayWirelessRevokesAnOldRetry() = verifyDisabledWirelessRetry(CarPlayConnectionMethods.WIRELESS, "CarPlay")

    @Test
    fun disablingCarLifeWirelessRevokesAnOldRetry() = verifyDisabledWirelessRetry(CarLifeConnectionMethods.WIFI_DIRECT, "CarLife")

    private fun verifyDisabledWirelessRetry(method: ConnectionMethodKey, label: String) {
        val app = application()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        app.settingsStore.update { it.copy(product = it.product.copy(projection = it.product.projection.withMethod(method))) }
        val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
            Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(method, ProjectionLaunchTrigger.USER_START))).setup()
        try {
            val activity = controller.get()
            val request = requireNotNull(shadowOf(activity).lastRequestedPermission)
            activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                IntArray(request.requestedPermissions.size) { PackageManager.PERMISSION_DENIED })
            shadowOf(Looper.getMainLooper()).idle()
            val shell = requireNotNull(activity.hostStore.mountedHostUi)
            val callbacks = ReflectionHelpers.getField<HostUiCallbacks>(shell, "callbacks")
            descendants(shell.root).filterIsInstance<ImageButton>().single {
                it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings)
            }.performClick()
            shell.restoreSettingsNavigationDestination("CONNECTION#protocol-${method.protocol.value}")
            val toggle = descendants(shell.root).filterIsInstance<Switch>().single {
                it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_settings_protocol_wireless_enabled, label)
            }
            (toggle.parent as View).performClick()
            shell.root.findViewById<View>(com.geekplay.ui.host.R.id.host_settings_back).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(app.settingsStore.load().product.projection.isMethodEnabled(method))
            assertTrue(descendants(shell.root).filterIsInstance<Button>().none {
                it.isShown && it.text == app.getString(com.geekplay.ui.host.R.string.host_ui_retry_connection)
            })
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            // Exercise a queued retry independently of the now-hidden button.
            callbacks.onRetryConnection()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
            assertFalse(activity.hostStore.connectionPending)
        } finally { controller.pause().stop().destroy() }
    }

    @Test
    fun deniedUsbPermissionWaitsForExplicitRetryInsteadOfRestartingOnResume() {
        val app = application()
        val device = Shadow.newInstanceOf(UsbDevice::class.java).apply {
            ReflectionHelpers.setField(this, "mName", "test-accessory")
            ReflectionHelpers.setField(this, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(this, "mProductId", 0x2d00)
            ReflectionHelpers.setField(this, "mConfigurations", emptyArray<UsbConfiguration>())
        }
        shadowOf(app.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(device, false)
        val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
            Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).putExtra(UsbManager.EXTRA_DEVICE, device)
                .putProjectionLaunchTarget(ProjectionLaunchTarget(CarLifeConnectionMethods.USB, ProjectionLaunchTrigger.USB_ATTACH))).setup()
        try {
            app.sendBroadcast(Intent("${app.packageName}.CARLIFE_USB_PERMISSION").setPackage(app.packageName)
                .putExtra(UsbManager.EXTRA_DEVICE, device).putExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(controller.get().hostStore.connectionPending)
            controller.pause().resume()
            assertFalse(controller.get().hostStore.connectionPending)
            assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
            val retry = descendants(requireNotNull(controller.get().hostStore.mountedHostUi).root)
                .filterIsInstance<Button>().single {
                    it.isShown && it.text == app.getString(com.geekplay.ui.host.R.string.host_ui_retry_connection)
                }
            assertTrue(retry.isEnabled)
            retry.performClick()
            assertTrue(controller.get().hostStore.connectionPending)
        } finally { controller.pause().stop().destroy() }
    }

    private fun application() = RuntimeEnvironment.getApplication() as ProjectionHostApplication
    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
