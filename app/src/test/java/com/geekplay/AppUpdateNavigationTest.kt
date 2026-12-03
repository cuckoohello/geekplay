package com.geekplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import com.geekplay.application.ProjectionPhase
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostConnectionUiState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class, qualifiers = "w1920dp-h720dp-land-mdpi")
class AppUpdateNavigationTest {
    @Test
    fun updateEntryTargetsItsSettingsGroupEvenAfterDeferredProtocolSelection() {
        for (deferredSelection in listOf(false, true)) {
            val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
            val original = app.settingsStore.load()
            app.settingsStore.save(original.copy(product = original.product.copy(projection = original.product.projection.withMethod(CarLifeConnectionMethods.USB))))
            val lifecycle = Robolectric.buildActivity(ProjectionHostActivity::class.java,
                Intent().putProjectionLaunchTarget(ProjectionLaunchTarget(CarLifeConnectionMethods.USB, ProjectionLaunchTrigger.USER_OPEN))).setup()
            try {
                val activity = lifecycle.get()
                val root = requireNotNull(activity.hostStore.mountedHostUi).root
                if (deferredSelection) root.findViewWithTag<Button>(CarPlayConnectionMethods.USB.protocol.value).performClick()
                val settings = descendants(root).first { it.contentDescription == app.getString(com.geekplay.ui.host.R.string.host_ui_open_connection_settings) }
                activity.openSoftwareUpdates { settings.performClick() }
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val current = lifecycle.get()
                assertEquals("SYSTEM#software-update", current.hostStore.mountedHostUi?.settingsNavigationDestination())
                assertTrue(current.hostStore.settings.isEditing)
                assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
                assertTrue(current.hostStore.applySettingsCommand(HostSettingsCommand.ChangeAutomaticUpdateCheck(false), HostConnectionUiState(), {}))
                current.hostStore.persistSettingsDraft()
                assertFalse(app.settingsStore.load().product.host.automaticUpdateCheckEnabled)
                assertEquals(ProjectionPhase.IDLE, app.projectionApplication.phase)
            } finally { lifecycle.pause().stop().destroy() }
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
