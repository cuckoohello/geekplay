package com.geekplay

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], application = ProjectionHostApplication::class, qualifiers = "w1920dp-h720dp-land-mdpi")
class HotspotCredentialEditingTest {
    @Test
    fun partialPasswordKeepsTheEditorAndFocusUntilTheEighthCharacterIsEntered() {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        val method = CarPlayConnectionMethods.WIRELESS
        app.settingsStore.update { it.copy(product = it.product.copy(projection = it.product.projection.withMethod(method))
            .withNetwork(method, ProjectionNetworkSettings(
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                manualHotspotSsid = "Test AP", manualHotspotPassphrase = "87654321",
                manualHotspotSecurity = ManualHotspotSecurity.WPA2,
            ))) }
        val controller = Robolectric.buildActivity(ProjectionHostActivity::class.java,
            Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(method, ProjectionLaunchTrigger.USER_SETTINGS))).setup()
        try {
            val activity = controller.get()
            activity.hostStore.mountedHostUi?.restoreSettingsNavigationDestination("CONNECTION#protocol-carplay")
            val root = requireNotNull(activity.hostStore.mountedHostUi).root
            val label = app.getString(com.geekplay.ui.host.R.string.host_settings_hotspot_password)
            fun password() = descendants(root).filterIsInstance<EditText>().single { it.contentDescription == label }
            val editor = password()
            editor.requestFocus()
            editor.setText("1234567")
            editor.setSelection(7)
            shadowOf(Looper.getMainLooper()).idle()
            assertSame("Validation must not replace an active password editor", editor, password())
            assertTrue(editor.hasFocus())
            assertEquals("1234567", activity.hostStore.settings.draftProduct.manualHotspot.passphrase)
            editor.text.append("8")
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(editor, password())
            assertTrue(editor.hasFocus())
            assertEquals("12345678", activity.hostStore.settings.draftProduct.manualHotspot.passphrase)
            assertEquals("12345678", app.settingsStore.load().product.manualHotspot.passphrase)
        } finally { controller.pause().stop().destroy() }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
