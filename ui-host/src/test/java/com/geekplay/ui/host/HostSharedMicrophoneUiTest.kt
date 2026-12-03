package com.geekplay.ui.host

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayHostUi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class HostSharedMicrophoneUiTest {
    @Test
    fun bothProtocolsShowOneSharedMicrophonePageAndUpdateMeterInPlace() {
        val context = RuntimeEnvironment.getApplication()
        for (protocol in listOf("carplay", "carlife")) {
            val commands = mutableListOf<HostSettingsCommand>()
            val state = HostSettingsUiState(
                productIdentity = ProductIdentity("GeekPlay", "geekplay"),
                draft = testProductSettings(audio = ProjectionAudioSettings(microphoneGainPercent = 170)),
                settingsProtocol = ProtocolId(protocol), availableHotspotModes = emptyList(),
                hotspotSummary = "", manualHotspotError = null, appVersionName = "test", canExitApplication = true,
                microphone = HostMicrophoneTestUiState(enabled = true, status = "Ready"))
            val view = GeekPlayHostUi.createSettingsView(context, state,
                commands = HostCommandCallbacks(settings = commands::add, connection = {}, protocol = {}, vehicle = {}, maintenance = {}))
            try {
                view.restoreNavigationDestination("SOUND#microphone")
                val root = view.view
                root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 1920, 720)
                val gain = root.findViewWithTag<View>(HostSettingsDynamicView.MICROPHONE_GAIN)
                assertNotNull("$protocol must expose shared gain", gain)
                val button = root.findViewWithTag<Button>(HostSettingsDynamicView.MICROPHONE_TEST)
                assertTrue(button.isEnabled)
                assertTrue("Microphone action must have a usable rendered area", button.width > 0 && button.height >= 44)
                commands.clear()
                button.performClick()
                assertEquals(listOf(HostSettingsCommand.ToggleMicrophoneTest), commands)
                val changed = state.copy(microphone = state.microphone.copy(running = true, peakPercent = 72, status = "Listening"))
                assertEquals(state.hostSettingsStructureKey(), changed.hostSettingsStructureKey())
                view.render(changed)
                assertSame(gain, root.findViewWithTag<View>(HostSettingsDynamicView.MICROPHONE_GAIN))
                assertEquals(context.getString(R.string.host_settings_microphone_stop), button.text)
                assertTrue(descendants(root).filterIsInstance<TextView>().any { it.text.toString() == "72%" })
            } finally { view.close() }
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
