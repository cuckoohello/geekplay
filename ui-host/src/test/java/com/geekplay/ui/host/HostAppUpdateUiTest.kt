package com.geekplay.ui.host

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], qualifiers = "w1920dp-h720dp-land-mdpi")
class HostAppUpdateUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val release = HostAppUpdateRelease("2.0.1", 12_600_000, "2026-12-03T00:00:00Z", "Improves connection reliability\nFixes known display issues")
    private val projection = testProjectionSettings()
    private val caps = listOf("carplay", "carlife").flatMap { name ->
        val protocol = ProtocolId(name)
        listOf(
            testHostConnectionCapability(protocol, ConnectionMethodKind.USB, true),
            testHostConnectionCapability(protocol, ConnectionMethodKind.WIRELESS, true,
                methodKey = ConnectionMethodKey(protocol, projection.methodFor(protocol))),
        )
    }

    @Test
    @Config(sdk = [28])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun updateRemindersNeverMoveTheHomeTabsConnectionCardsSettingsOrConnectButton() {
        for ((width, height) in listOf(1920 to 720, 1024 to 600, 800 to 600, 720 to 600, 600 to 600, 540 to 600, 520 to 600, 320 to 480)) {
            var updateOpens = 0
            val home = HostConnectionHomeUi(context, "GeekPlay", geekPlayHostPalette(false), {}, {}, {}, onOpenSoftwareUpdates = { updateOpens++ })
            try {
                val idle = HostUiState(false, false, false, projection, HostConnectionUiState(capabilities = caps))
                home.render(idle)
                layout(home.view, width, height)
                val stable = descendants(home.view).filter { view ->
                    view.tag in setOf(HOST_PROTOCOL_SELECTOR_TAG, HOST_WIRED_PATH_CARD_TAG, HOST_WIRELESS_PATH_CARD_TAG) ||
                        view is Button && view.visibility == View.VISIBLE ||
                        view.contentDescription == context.getString(R.string.host_ui_open_connection_settings)
                }.toList()
                val settingsButton = stable.first { it.contentDescription == context.getString(R.string.host_ui_open_connection_settings) }
                val before = stable.associateWith(::bounds)
                for (status in listOf(HostAppUpdateStatus.AVAILABLE, HostAppUpdateStatus.DOWNLOADING, HostAppUpdateStatus.READY_TO_INSTALL)) {
                    home.render(idle.copy(appUpdate = HostAppUpdateUiState(status, release)))
                    layout(home.view, width, height)
                    stable.forEach { assertEquals("$width x $height: update must not move ${it.tag}", before[it], bounds(it)) }
                    val update = home.view.findViewWithTag<TextView>(HOST_APP_UPDATE_TAG)
                    val compact = width < 800
                    assertEquals(if (compact) View.GONE else View.VISIBLE, update.visibility)
                    assertEquals(if (compact) View.VISIBLE else View.GONE, home.view.findViewWithTag<View>(HOST_APP_UPDATE_BADGE_TAG).visibility)
                    if (!compact) assertTrue("Update overlaps settings", bounds(update).right <= bounds(settingsButton).left)
                    if (width >= 520) {
                        val selector = home.view.findViewWithTag<View>(HOST_PROTOCOL_SELECTOR_TAG)
                        val entry = if (compact) settingsButton else update
                        assertTrue("$width: update entry overlaps protocol tabs", bounds(selector).right <= bounds(entry).left)
                    }
                }
                if (width < 800) settingsButton.performClick() else home.view.findViewWithTag<TextView>(HOST_APP_UPDATE_TAG).performClick()
                assertEquals(1, updateOpens)
                home.render(idle.copy(connection = idle.connection.copy(phase = HostConnectionPhase.CONNECTED)))
                assertEquals(View.GONE, home.view.findViewWithTag<TextView>(HOST_APP_UPDATE_TAG).visibility)
            } finally { home.close() }
        }
    }

    @Test
    fun updateStatusAndProgressKeepTheSettingsWorkspaceAndControlsAlive() {
        val commands = mutableListOf<HostUiCommand>()
        val callbacks = callbacks(commands)
        val original = settings()
        val ui = GeekPlayHostUi.createSettingsView(context, original, commands = callbacks)
        try {
            ui.restoreNavigationDestination("SYSTEM#software-update")
            layout(ui.view, 1920, 720)
            val updater = requireNotNull(ui.view.findViewWithTag<HostAppUpdateSettingsView>(HOST_UPDATE_SETTINGS_TAG))
            val auto = descendants(updater).filterIsInstance<Switch>().single()
            val check = descendants(updater).filterIsInstance<Button>().first()
            val workspace = ui.view.findViewById<View>(R.id.host_settings_workspace)
            for (status in listOf(HostAppUpdateStatus.CHECKING, HostAppUpdateStatus.AVAILABLE, HostAppUpdateStatus.DOWNLOADING, HostAppUpdateStatus.READY_TO_INSTALL)) {
                ui.render(original.copy(appUpdate = HostAppUpdateUiState(status, release, downloadPercent = 35)))
                layout(ui.view, 1920, 720)
                assertSame(updater, ui.view.findViewWithTag(HOST_UPDATE_SETTINGS_TAG))
                assertSame(workspace, ui.view.findViewById(R.id.host_settings_workspace))
                assertSame(auto, descendants(updater).filterIsInstance<Switch>().single())
                assertSame(check, descendants(updater).filterIsInstance<Button>().first())
            }
            assertTrue("Rendering must not submit settings commands", commands.isEmpty())
            (auto.parent as View).performClick()
            assertEquals(listOf(HostSettingsCommand.ChangeAutomaticUpdateCheck(false), HostSettingsCommand.Persist), commands)
        } finally { ui.close() }
    }

    @Test
    fun incompatibleFeedExplainsTheProblemAndProjectionLocksInstallationOnly() {
        val commands = mutableListOf<HostUiCommand>()
        val ui = GeekPlayHostUi.createSettingsView(context, settings(), commands = callbacks(commands))
        try {
            ui.restoreNavigationDestination("SYSTEM#software-update")
            ui.render(settings().copy(appUpdate = HostAppUpdateUiState(HostAppUpdateStatus.SOURCE_MISMATCH)))
            layout(ui.view, 1920, 720)
            assertTrue(descendants(ui.view).filterIsInstance<TextView>().any { it.text == context.getString(R.string.host_update_source_mismatch) })
            val connected = settings().copy(connection = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED),
                appUpdate = HostAppUpdateUiState(HostAppUpdateStatus.READY_TO_INSTALL, release, canInstall = false))
            ui.render(connected)
            layout(ui.view, 1920, 720)
            val install = descendants(ui.view).filterIsInstance<Button>().first { it.text == context.getString(R.string.host_update_install) }
            assertFalse(install.isEnabled)
            assertTrue(descendants(ui.view).filterIsInstance<Button>().first { it.text == context.getString(R.string.host_update_check_again) }.isEnabled)
        } finally { ui.close() }
    }

    private fun settings() = HostSettingsUiState(ProductIdentity("GeekPlay", "geekplay"), testProductSettings(),
        availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P), hotspotSummary = "", manualHotspotError = null,
        appVersionName = "2.0.0", canExitApplication = true, connection = HostConnectionUiState(capabilities = caps))

    private fun callbacks(commands: MutableList<HostUiCommand>) = HostCommandCallbacks(commands::add, commands::add, commands::add, commands::add, commands::add)

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun bounds(view: View): Rect {
        var x = view.left
        var y = view.top
        var parent = view.parent as? View
        while (parent != null) { x += parent.left; y += parent.top; parent = parent.parent as? View }
        return Rect(x, y, x + view.width, y + view.height)
    }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }
}
