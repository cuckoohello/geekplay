package com.geekplay

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.host.*
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class HeadUnitInformationUiTest {
    private fun info() = HostHeadUnitInfo("geely.e01.ge13.gkui", "geely", "ge13", "e01", "gkui",
        "NEUSOFT", "NEUSOFT", "E01", "GE13QJ", "GE13QJ", "NEUSOFT/GE13QJ/test", "test-build",
        "5.1", 22, 1920, 720, 160, 1920, 720)

    @Test fun copyDocumentContainsTheIdentificationInputsButNoSensitiveFields() {
        val json = JSONObject(headUnitInformationJson(info(), HostHevcTestStatus.PASSED))
        assertEquals("E01", json.getJSONObject("androidBuild").getString("model"))
        assertEquals("NEUSOFT/GE13QJ/test", json.getJSONObject("androidBuild").getString("fingerprint"))
        assertEquals("PASSED", json.getString("hardwareHevcTest"))
        val text = json.toString().lowercase()
        for (field in listOf("serial", "password", "passphrase", "latitude", "longitude", "macaddress")) assertFalse(text.contains(field))
    }

    @Test fun missingVehicleProfileStillKeepsEveryRawMatchingField() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val raw = HeadUnitBuildIdentity("NewMaker", "NewBrand", "NewModel", "NewProduct", "NewDevice",
                "NewBrand/NewDevice/build", "NewBuild", 28)
            val result = headUnitInformation(activity.get(), raw, null)
            assertEquals("android.standard", result.profileId)
            val json = JSONObject(headUnitInformationJson(result, HostHevcTestStatus.NOT_TESTED)).getJSONObject("androidBuild")
            assertEquals(raw.manufacturer, json.getString("manufacturer"))
            assertEquals(raw.brand, json.getString("brand"))
            assertEquals(raw.model, json.getString("model"))
            assertEquals(raw.product, json.getString("product"))
            assertEquals(raw.device, json.getString("device"))
            assertEquals(raw.fingerprint, json.getString("fingerprint"))
            assertEquals(raw.display, json.getString("display"))
            assertEquals(raw.apiLevel, json.getInt("apiLevel"))
        } finally { activity.pause().stop().destroy() }
    }

    @Test fun unmatchedVehicleShowsMatchingFieldsBeforeAdaptationResults() = withSettings { view, initial, events ->
        val unknown = initial.copy(headUnitInfo = info().copy(profileId = "android.standard", vehicleModel = "generic"))
        view.render(unknown)
        open(view, "SYSTEM", "head-unit-info")
        val texts = view.view.texts()
        assertTrue(texts.contains("未识别车型（通用 Android）"))
        for (label in listOf("Model", "Device", "Brand", "Fingerprint")) {
            assertTrue("$label should precede the profile result", texts.indexOf(label) < texts.indexOf("Profile"))
        }
        assertTrue(texts.contains("E01"))
        assertTrue(texts.contains("NEUSOFT/GE13QJ/test"))
        view.view.descendants().filterIsInstance<Button>().single { it.text == "复制信息" }.performClick()
        assertTrue(events.contains(HostMaintenanceCommand.CopyHeadUnitInfo))
    }

    @Test fun headUnitPageExposesReadOnlyInformationAndAnIdleOnlyHevcTest() = withSettings { view, initial, events ->
        open(view, "SYSTEM", "head-unit-info")
        assertTrue(view.view.texts().contains("NEUSOFT/GE13QJ/test"))
        val copy = view.view.descendants().filterIsInstance<Button>().single { it.text == "复制信息" }
        copy.performClick()
        assertTrue(events.contains(HostMaintenanceCommand.CopyHeadUnitInfo))
        val test = view.view.findViewWithTag<View>(HostSettingsDynamicView.HEVC_TEST_ACTION)
        assertTrue(test.isEnabled)
        test.performClick()
        assertTrue(events.contains(HostMaintenanceCommand.TestHardwareHevc))
        view.render(initial.copy(connection = initial.connection.copy(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)))
        assertFalse(view.view.findViewWithTag<View>(HostSettingsDynamicView.HEVC_TEST_ACTION).isEnabled)
        assertTrue(view.view.findViewWithTag<View>(HostSettingsDynamicView.READ_ONLY_INFORMATION).isEnabled)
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
        open(view, "SYSTEM", "head-unit-info")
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

    private fun withSettings(block: (HostSettingsView, HostSettingsUiState, MutableList<HostUiCommand>) -> Unit) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val context = activity.get().createConfigurationContext(Configuration(activity.get().resources.configuration).apply {
            densityDpi = 160; screenWidthDp = 1920; screenHeightDp = 720
            orientation = Configuration.ORIENTATION_LANDSCAPE; setLocale(Locale.SIMPLIFIED_CHINESE)
        })
        context.resources.displayMetrics.widthPixels = 1920; context.resources.displayMetrics.heightPixels = 720
        val state = HostSettingsUiState(productIdentity = com.geekplay.configuration.ProductIdentity("GeekPlay", "geekplay"),
            draft = testProductSettings(host = HostSettings(appearance = HostAppearance.DARK)),
            availableHotspotModes = emptyList(), hotspotSummary = "", manualHotspotError = null,
            appVersionName = "test", canExitApplication = true, headUnitInfo = info())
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
