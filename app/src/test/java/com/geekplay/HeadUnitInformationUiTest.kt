package com.geekplay

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.host.*
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class HeadUnitInformationUiTest {
    @Test fun headUnitSettingsLinkToTheSharedReadOnlyCheckWithoutCopyOrHevcProbe() = withSettings { view, initial, events ->
        open(view, "SYSTEM", "local-tools")
        val button = view.view.descendants().filterIsInstance<Button>().single { it.text.toString() == "检查车机" }
        assertTrue(button.performClick())
        assertEquals(listOf(HostMaintenanceCommand.OpenHeadUnitCheck), events.filterIsInstance<HostMaintenanceCommand>())
        assertFalse(view.view.texts().any { it in setOf("复制信息", "H.265 硬件测试", "Fingerprint", "Profile") })

        view.render(initial.copy(connection = initial.connection.copy(phase = HostConnectionPhase.CONNECTING)))
        assertTrue(view.view.findViewWithTag<View>(HostSettingsDynamicView.READ_ONLY_INFORMATION).isEnabled)
    }

    @Test fun diagnosticsOfferHeadUnitCheckAndSessionLogExport() = withSettings { view, _, events ->
        open(view, "SYSTEM", "local-tools")
        assertNotNull(view.view.findViewWithTag<View>(HostSettingsDynamicView.MEDIA_METRICS))
        assertNotNull(view.view.findViewWithTag<View>(HostSettingsDynamicView.DEBUG_LOGS))
        assertFalse(view.view.texts().any { it == "打开蓝牙设置" || it == "为投屏启用麦克风" })
        assertTrue(view.view.texts().contains("导出会话日志"))
        val export = view.view.descendants().filterIsInstance<Button>().single { it.text.toString() == "导出" }
        assertTrue(export.performClick())
        assertEquals(
            listOf(HostMaintenanceCommand.ExportSessionLog),
            events.filterIsInstance<HostMaintenanceCommand>(),
        )
    }

    @Test fun missingNotificationPermissionAppearsUnderSystemPermissions() = withSettings(
        configure = { it.copy(canEnableNotificationControls = true) },
    ) { view, initial, events ->
        open(view, "SYSTEM", "permissions")
        assertTrue(view.view.texts().contains("启用投屏通知栏控制"))
        val enable = view.view.descendants().filterIsInstance<Button>().single { it.text.toString() == "启用" }
        assertTrue(enable.performClick())
        assertEquals(
            listOf(HostMaintenanceCommand.EnableNotificationControls),
            events.filterIsInstance<HostMaintenanceCommand>(),
        )
        view.render(initial.copy(connection = initial.connection.copy(
            phase = HostConnectionPhase.CONNECTED,
            disconnectEnabled = true,
        )))
        layout(view.view)
        assertFalse(
            view.view.descendants().filterIsInstance<Button>()
                .single { it.text.toString() == "启用" }
                .isEnabled,
        )
    }

    @Test fun microphonePermissionLivesUnderSoundAndLocksDuringConnection() = withSettings(
        configure = { it.copy(canEnableMicrophone = true) },
    ) { view, initial, _ ->
        open(view, "SOUND", "microphone")
        assertTrue(view.view.texts().contains("为投屏启用麦克风"))
        val enable = view.view.descendants().filterIsInstance<Button>().single { it.text.toString() == "启用" }
        assertTrue(enable.isEnabled)

        view.render(initial.copy(connection = initial.connection.copy(
            phase = HostConnectionPhase.CONNECTED,
            disconnectEnabled = true,
        )))
        layout(view.view)
        assertFalse(
            view.view.descendants().filterIsInstance<Button>()
                .single { it.text.toString() == "启用" }
                .isEnabled,
        )
    }

    @Test fun locationDetailsRefreshInPlaceAndDoNotConfuseEnabledWithShared() = withSettings { view, initial, events ->
        open(view, "DRIVING", "location")
        assertTrue(events.contains(HostSettingsCommand.ObserveLocationPage(true)))
        val detail = view.view.findViewById<View>(com.geekplay.ui.host.R.id.host_settings_detail_pane)
        val located = initial.copy(location = HostLocationUiState(HostLocationStatus.LOCATED, HostLocationProvider.GPS,
            8.0, 2, HostLocationSharingStatus.WAITING_FOR_PHONE))
        view.render(located)
        assertTrue(view.view.texts().contains("已定位"))
        assertTrue(view.view.texts().contains("约 8 米"))
        assertTrue(view.view.texts().contains("2 秒前"))
        assertTrue(view.view.texts().contains("等待手机请求"))
        view.render(located.copy(location = located.location.copy(sharing = HostLocationSharingStatus.PROVIDING)))
        assertSame(detail, view.view.findViewById<View>(com.geekplay.ui.host.R.id.host_settings_detail_pane))
        assertTrue(view.view.texts().contains("正在提供位置"))
        open(view, "SYSTEM", "local-tools")
        assertEquals(HostSettingsCommand.ObserveLocationPage(false), events.filterIsInstance<HostSettingsCommand.ObserveLocationPage>().last())
    }

    @Test fun coordinatesDistinguishFreshStaleAndUnavailableFixesWithoutRebuildingThePage() = withSettings { view, initial, _ ->
        open(view, "DRIVING", "location")
        assertTrue(view.view.texts().contains("暂无坐标"))
        val detail = view.view.findViewById<View>(com.geekplay.ui.host.R.id.host_settings_detail_pane)
        val located = initial.copy(location = HostLocationUiState(status = HostLocationStatus.LOCATED,
            latitudeDegrees = 31.123456, longitudeDegrees = 121.123456))
        view.render(located)
        assertTrue(view.view.texts().contains("当前位置"))
        assertTrue(view.view.texts().contains("31.123456° N，121.123456° E"))
        view.render(located.copy(location = located.location.copy(status = HostLocationStatus.STALE,
            latitudeDegrees = -31.123456, longitudeDegrees = -121.123456)))
        assertSame(detail, view.view.findViewById<View>(com.geekplay.ui.host.R.id.host_settings_detail_pane))
        assertTrue(view.view.texts().contains("上次坐标（已过期）"))
        assertFalse(view.view.texts().contains("当前位置"))
        assertTrue(view.view.texts().contains("31.123456° S，121.123456° W"))
        view.render(initial)
        assertTrue(view.view.texts().contains("暂无坐标"))
        assertFalse(view.view.texts().any { it.contains("121.123456") })
    }

    private fun withSettings(
        configure: (HostSettingsUiState) -> HostSettingsUiState = { it },
        block: (HostSettingsView, HostSettingsUiState, MutableList<HostUiCommand>) -> Unit,
    ) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val context = activity.get().createConfigurationContext(Configuration(activity.get().resources.configuration).apply {
            densityDpi = 160; screenWidthDp = 1920; screenHeightDp = 720
            orientation = Configuration.ORIENTATION_LANDSCAPE; setLocale(Locale.SIMPLIFIED_CHINESE)
        })
        context.resources.displayMetrics.widthPixels = 1920; context.resources.displayMetrics.heightPixels = 720
        val state = configure(HostSettingsUiState(
            productIdentity = com.geekplay.configuration.ProductIdentity("GeekPlay", "geekplay"),
            draft = testProductSettings(host = HostSettings(appearance = HostAppearance.DARK)),
            availableHotspotModes = emptyList(), hotspotSummary = "", manualHotspotError = null,
            appVersionName = "test", canExitApplication = true,
        ))
        val events = mutableListOf<HostUiCommand>()
        val view = GeekPlayHostUi.createSettingsView(context, state,
            commands = HostCommandCallbacks(settings = events::add, connection = events::add, vehicle = events::add,
                maintenance = events::add, protocol = events::add))
        activity.get().setContentView(view.view)
        layout(view.view)
        try { block(view, state, events) } finally { view.close(); activity.pause().stop().destroy() }
    }
    private fun open(view: HostSettingsView, category: String, group: String) {
        view.view.findViewWithTag<View>(category).performClick(); layout(view.view)
        view.view.findViewWithTag<View>(group).performClick(); layout(view.view)
    }
    private fun layout(view: View) {
        view.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, 1920, 720)
    }
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (n in 0 until childCount) yieldAll(getChildAt(n).descendants())
    }
    private fun View.texts() = descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()
}
