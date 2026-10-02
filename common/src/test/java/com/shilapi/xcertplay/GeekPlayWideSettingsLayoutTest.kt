package com.shilapi.xcertplay

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GeekPlayWideSettingsLayoutTest {
    @Before
    fun setUpGkuiPlatform() {
        installGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @After
    fun tearDownGkuiPlatform() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @Test
    fun legacyHomeIntentOpensMinimalConnectionPageWithoutBluetoothDevice() {
        ShadowBuild.setProduct("GKUI")
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessBluetoothAddress(RuntimeEnvironment.getApplication(), "")
        AirPlayPersistence.saveWirelessHotspotMode(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.WIFI_P2P,
        )
        val activity = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "home"),
        ).setup().get()
        setWirelessCandidates(activity, emptyList())
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertContains(
            activity,
            visibleText,
            R.string.app_name,
            R.string.settings_category_carplay,
            R.string.settings_category_advanced,
            R.string.settings_category_display,
            R.string.settings_category_audio,
            R.string.settings_category_diagnostics,
            R.string.wired_carplay_title,
            R.string.wireless_carplay_title,
            R.string.wired_waiting_for_iphone,
            R.string.wired_connect_instruction,
            R.string.connect_iphone_to_vehicle_bluetooth,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        assertEquals(
            1,
            visibleText.count { it == activity.getString(R.string.settings_category_carplay) },
        )
        assertFalse(visibleText.contains(activity.getString(R.string.connect_selected_iphone)))
        assertFalse(visibleText.contains(activity.getString(R.string.choose_iphone)))
        assertFalse(visibleText.contains(activity.getString(R.string.connect_when_open)))
        val body = (root as ViewGroup).getChildAt(0) as ViewGroup
        val navigation = body.getChildAt(0) as ViewGroup
        val workspace = body.getChildAt(1) as ViewGroup
        val workspaceContent = workspace.getChildAt(0) as ViewGroup
        assertEquals(2, navigation.childCount)
        assertFalse(body.getChildAt(1) is ScrollView)
        assertEquals(1, workspaceContent.childCount)
        assertEquals(3, (workspaceContent.getChildAt(0) as ViewGroup).childCount)
        val wiredPrompt = requireNotNull(
            findText(root, activity.getString(R.string.wired_waiting_for_iphone)),
        )
        assertEquals(
            Gravity.CENTER_HORIZONTAL,
            wiredPrompt.gravity and Gravity.HORIZONTAL_GRAVITY_MASK,
        )
        saveScreenshot(root, "connection-no-bluetooth-iphone")
        activity.finish()
    }

    @Test
    fun nonGkuiSystemWithStandardBluetoothCanEnableWireless() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        ShadowBuild.setProduct("GKUI")
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)

        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val root = layoutRoot(activity)
        val text = visibleText(root)
        val wirelessSwitch = requireNotNull(
            findSwitch(root, activity.getString(R.string.wireless_carplay_title)),
        )

        assertFalse(text.contains(activity.getString(R.string.wireless_bluetooth_unavailable)))
        assertTrue(wirelessSwitch.isEnabled)
        assertTrue(wirelessSwitch.isChecked)
        assertTrue(text.contains(activity.getString(R.string.wifi_direct)))
        assertTrue(text.contains(activity.getString(R.string.fixed_head_unit_hotspot)))
        saveScreenshot(root, "connection-android-rfcomm")
        activity.finish()
    }

    @Test
    fun nonGkuiHeadUnitHotspotRequiresManualSettings() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessHotspotMode(
            application,
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val connectionText = visibleText(layoutRoot(activity))
        assertContains(
            activity,
            connectionText,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.settings_category_diagnostics),
            ),
        ).performClick()
        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.wireless_settings)),
        ).performClick()
        val root = layoutRoot(activity)
        val text = visibleText(root)

        assertContains(
            activity,
            text,
            R.string.manual_user_hotspot_description,
            R.string.open_network_settings,
            R.string.hotspot_ssid,
            R.string.hotspot_password,
            R.string.hotspot_channel,
        )
        assertFalse(text.contains(activity.getString(R.string.head_unit_hotspot_detecting)))
        saveScreenshot(root, "wireless-manual-head-unit-hotspot")
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        activity.finish()
    }

    @Test
    fun nonGkuiSettingsExposeNavigationStreamsWithoutOemControls() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        val audioText = openCategory(activity, R.string.settings_category_audio)
        assertTrue(audioText.contains(activity.getString(R.string.navigation_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.navigation_test_channel)))
        assertTrue(audioText.contains("0"))
        assertTrue(audioText.contains("18"))
        saveScreenshot(layoutRoot(activity), "audio-standard-android")

        val drivingText = openCategory(activity, R.string.settings_category_advanced)
        assertFalse(drivingText.contains(activity.getString(R.string.steering_wheel_siri)))
        assertTrue(
            drivingText.any {
                it.contains(activity.getString(R.string.steering_wheel_siri_command))
            },
        )

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertFalse(systemText.contains(activity.getString(R.string.root_probe_run)))
        activity.finish()
    }

    @Test
    @Config(sdk = [23], qualifiers = "w1920dp-h720dp-land")
    fun api23NonGkuiSettingsExposeNavigationStreamsWithoutOemControls() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        val audioText = openCategory(activity, R.string.settings_category_audio)
        assertTrue(audioText.contains(activity.getString(R.string.navigation_channel)))
        assertTrue(audioText.contains("0"))
        assertTrue(audioText.contains("18"))

        val drivingText = openCategory(activity, R.string.settings_category_advanced)
        assertFalse(drivingText.contains(activity.getString(R.string.steering_wheel_siri)))

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertFalse(systemText.contains(activity.getString(R.string.root_probe_run)))
        activity.finish()
    }

    @Test
    @Config(sdk = [31], qualifiers = "w1920dp-h720dp-land")
    fun standardBluetoothShowsPermissionActionWhenNearbyDevicesIsDenied() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        AirPlayPersistence.saveWirelessEnabled(application, true)

        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertTrue(visibleText.contains(activity.getString(R.string.stage_connection_permission)))
        assertTrue(visibleText.contains(activity.getString(R.string.grant_bluetooth_permission)))
        saveScreenshot(root, "connection-android-rfcomm-permission")
        activity.finish()
    }

    @Test
    fun firstWirelessConnectionShowsOneDeviceAndOneManualAction() {
        ShadowBuild.setProduct("GKUI")
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessBluetoothAddress(RuntimeEnvironment.getApplication(), "")
        AirPlayPersistence.saveWirelessHotspotMode(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.WIFI_P2P,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(
            activity,
            listOf(WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Family iPhone")),
        )
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertTrue(visibleText.contains("Family iPhone"))
        assertEquals(
            1,
            visibleText.count { it == activity.getString(R.string.connect_selected_iphone) },
        )
        assertFalse(visibleText.contains(activity.getString(R.string.choose_iphone)))
        assertFalse(visibleText.contains(activity.getString(R.string.remembered_iphones)))
        val deviceBounds = globalBounds(requireNotNull(findText(root, "Family iPhone")))
        val connectBounds = globalBounds(
            requireNotNull(
                findText(root, activity.getString(R.string.connect_selected_iphone)),
            ),
        )
        assertTrue(connectBounds.top > deviceBounds.bottom)
        saveScreenshot(root, "connection-first-wireless")
        activity.finish()
    }

    @Test
    fun multipleCurrentIphonesRequireAnExplicitChoice() {
        ShadowBuild.setProduct("GKUI")
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessBluetoothAddress(RuntimeEnvironment.getApplication(), "")
        AirPlayPersistence.saveWirelessHotspotMode(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.WIFI_P2P,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(
            activity,
            listOf(
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:01", "Driver iPhone"),
                WirelessBluetoothDevice("AA:BB:CC:DD:EE:02", "Passenger iPhone"),
            ),
        )
        val visibleText = visibleText(layoutRoot(activity))

        assertTrue(visibleText.contains(activity.getString(R.string.choose_iphone)))
        assertTrue(visibleText.contains(activity.getString(R.string.select_iphone_to_connect)))
        assertFalse(
            visibleText.contains(
                activity.getString(R.string.connect_iphone_to_vehicle_bluetooth),
            ),
        )
        assertFalse(visibleText.contains(activity.getString(R.string.connect_selected_iphone)))
        activity.finish()
    }

    @Test
    fun keepsLowFrequencySettingsOutsideTheConnectionPage() {
        ShadowBuild.setProduct("GKUI")
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())

        assertContains(
            activity,
            openCategory(activity, R.string.settings_category_display),
            R.string.resolution,
            R.string.frame_rate,
            R.string.efficient_video,
            R.string.full_screen,
            R.string.physical_size_basis,
            R.string.physical_length,
            R.string.hide_top_bar,
            R.string.hide_bottom_bar,
            R.string.draw_outside_safe_area,
            R.string.airplay_icon,
            R.string.choose_image,
            R.string.default_icon,
            R.string.safe_area,
            R.string.reset_safe_area,
        )
        assertContains(
            activity,
            openCategory(activity, R.string.settings_category_audio),
            R.string.media_output_channel,
            R.string.media_output_preview,
            R.string.shared_audio_focus,
            R.string.main_media_audio_buffer,
            R.string.navigation_channel,
            R.string.navigation_ducking,
            R.string.navigation_test_channel,
        )
        assertContains(
            activity,
            openCategory(activity, R.string.settings_category_advanced),
            R.string.steering_wheel_siri,
            R.string.right_hand_drive,
            R.string.hud_navigation,
            R.string.report_location_to_iphone,
            R.string.gps_status_description,
            R.string.steering_wheel_controls,
            R.string.steering_wheel_reset,
        )
        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertContains(
            activity,
            systemText,
            R.string.connect_when_open,
            R.string.open_after_car_starts,
            R.string.wireless_settings,
            R.string.manufacturer,
            R.string.model,
            R.string.oem_label,
            R.string.app_language,
            R.string.app_permissions,
            R.string.media_metrics,
            R.string.audio_diagnostics,
            R.string.debug_logs,
            R.string.root_probe_run,
            R.string.about_geekplay,
            R.string.save_diagnostic_report,
            R.string.exit_application,
        )
        captureSetting(activity, R.string.media_metrics, "migration-diagnostics")
        activity.finish()
    }

    @Test
    fun wirelessSettingsRetainNetworkAndRememberedDeviceManagement() {
        ShadowBuild.setProduct("GKUI")
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val rememberedDevice = WirelessCarPlayDevice(
            "AA:BB:CC:DD:EE:01",
            "Family iPhone",
        )
        AirPlayPersistence.rememberWirelessCarPlayDevice(activity, rememberedDevice)
        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.settings_category_diagnostics),
            ),
        ).performClick()
        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.wireless_settings)),
        ).performClick()
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertContains(
            activity,
            visibleText,
            R.string.wireless_settings,
            R.string.remembered_iphones,
            R.string.remembered_iphones_description,
            R.string.forget_device,
            R.string.hotspot_ssid,
            R.string.hotspot_password,
            R.string.hotspot_channel,
        )
        assertTrue(visibleText.contains(rememberedDevice.name))
        activity.finish()
    }

    private fun setWirelessCandidates(
        activity: GeekPlayActivity,
        devices: List<WirelessBluetoothDevice>,
    ) {
        val stateClass = Class.forName(
            "${GeekPlayActivity::class.java.name}\$AutomaticLookupState",
        )
        val ready = requireNotNull(stateClass.enumConstants)
            .single { (it as Enum<*>).name == "READY" }
        ReflectionHelpers.setField(activity, "iphoneLookupGeneration", Int.MAX_VALUE)
        ReflectionHelpers.setField(activity, "iphoneLookupState", ready)
        ReflectionHelpers.setField(activity, "connectedIphoneCandidates", devices)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
    }

    private fun layoutRoot(activity: GeekPlayActivity): View {
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1920, 720)
        return root
    }

    private fun captureSetting(activity: GeekPlayActivity, label: Int, name: String) {
        val root = layoutRoot(activity)
        val target = requireNotNull(findText(root, activity.getString(label)))
        var ancestor = target.parent
        while (ancestor != null && ancestor !is ScrollView) ancestor = ancestor.parent
        val scroll = requireNotNull(ancestor as? ScrollView)
        val position = Rect()
        target.getDrawingRect(position)
        scroll.offsetDescendantRectToMyCoords(target, position)
        scroll.scrollTo(0, scroll.scrollY + position.top - 24)
        val visible = Rect()
        assertTrue("Setting is not reachable: ${target.text}", target.getGlobalVisibleRect(visible))
        assertEquals(target.height, visible.height())
        saveScreenshot(root, name)
    }

    private fun openCategory(activity: GeekPlayActivity, category: Int): List<String> {
        val root = layoutRoot(activity)
        requireNotNull(findText(root, activity.getString(category))).performClick()
        return visibleText(layoutRoot(activity))
    }

    private fun assertContains(
        activity: GeekPlayActivity,
        text: List<String>,
        vararg resources: Int,
    ) {
        resources.forEach { resource ->
            val expected = activity.getString(resource)
            assertTrue("Missing setting: $expected", text.any { it.contains(expected) })
        }
    }

    private fun visibleText(view: View): List<String> =
        mutableListOf<String>().also { collectText(view, it) }

    private fun collectText(view: View, output: MutableList<String>) {
        if (view is TextView) output += view.text.toString()
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                collectText(view.getChildAt(index), output)
            }
        }
    }

    private fun findText(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString() == text) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findText(view.getChildAt(index), text)?.let { return it }
            }
        }
        return null
    }

    private fun findSwitch(view: View, description: String): Switch? {
        if (view is Switch && view.contentDescription == description) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findSwitch(view.getChildAt(index), description)?.let { return it }
            }
        }
        return null
    }

    private fun globalBounds(view: View): Rect =
        Rect().also { assertTrue(view.getGlobalVisibleRect(it)) }

    private fun saveScreenshot(root: View, name: String) {
        val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val sampledColors = mutableSetOf<Int>()
        for (y in 0 until bitmap.height step 24) {
            for (x in 0 until bitmap.width step 24) {
                sampledColors += bitmap.getPixel(x, y)
            }
        }
        assertTrue(
            "Screenshot $name is blank or has too little pixel variation: ${sampledColors.size} colors",
            sampledColors.size >= 8,
        )
        val file = File("build/reports/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
