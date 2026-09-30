package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GeekPlayWideSettingsLayoutTest {
    @Test
    fun rendersWideHomeWithoutAnAppHeader() {
        val activity = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "home"),
        ).setup().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1920, 720)

        val rootLayout = root as ViewGroup
        val visibleText = mutableListOf<String>()
        collectText(root, visibleText)
        assertEquals(1, rootLayout.childCount)
        assertEquals(3, (rootLayout.getChildAt(0) as ViewGroup).childCount)
        assertContains(
            activity,
            visibleText,
            R.string.app_name,
            R.string.connect_carplay,
            R.string.settings,
            R.string.car_home,
        )
        assertEquals(
            0,
            activity.window.attributes.flags and
                android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
        )
        assertEquals(
            0,
            activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN,
        )
        activity.finish()
    }

    @Test
    fun rendersWideCarPlaySettingsAtHeadUnitResolution() {
        ShadowBuild.setProduct("GKUI")
        val activity = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "settings"),
        ).setup().get()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = content.getChildAt(0)
        val width = 1920
        val height = 720
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)

        val visibleText = mutableListOf<String>()
        collectText(root, visibleText)
        assertFalse(visibleText.contains(activity.getString(R.string.settings_title_compact)))
        assertContains(
            activity,
            visibleText,
            R.string.settings_category_carplay,
            R.string.wired_carplay_title,
            R.string.wireless_carplay_title,
            R.string.connect_when_open,
            R.string.open_after_car_starts,
            R.string.back,
        )

        AirPlayPersistence.saveWirelessHotspotMode(activity, WirelessHotspotMode.MANUAL)
        val rememberedDevice =
            WirelessCarPlayDevice("AA:BB:CC:DD:EE:01", "Family iPhone")
        AirPlayPersistence.rememberWirelessCarPlayDevice(activity, rememberedDevice)
        val wirelessLabel = requireNotNull(
            findText(root, activity.getString(R.string.wireless_carplay_title)),
        )
        (wirelessLabel.parent.parent as View).performClick()
        val refreshedRoot = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        refreshedRoot.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        refreshedRoot.layout(0, 0, width, height)
        val wirelessDetailText = mutableListOf<String>()
        collectText(refreshedRoot, wirelessDetailText)
        assertTrue(
            wirelessDetailText.any {
                it.contains(activity.getString(R.string.wireless_network_mode))
            },
        )
        assertContains(
            activity,
            wirelessDetailText,
            R.string.fixed_head_unit_hotspot,
            R.string.fixed_head_unit_hotspot_description,
            R.string.wifi_direct,
            R.string.wifi_direct_mode_description,
            R.string.current_selection,
            R.string.available_iphones,
            R.string.available_iphones_description,
            R.string.connect_selected_iphone,
            R.string.select_iphone_to_connect,
            R.string.remembered_iphones,
            R.string.remembered_iphones_description,
            R.string.forget_device,
            R.string.hotspot_ssid,
            R.string.hotspot_password,
            R.string.hotspot_channel,
        )
        assertTrue(wirelessDetailText.contains(rememberedDevice.name))
        assertTrue(
            wirelessDetailText.contains(
                activity.getString(
                    R.string.bluetooth_saved_device_summary,
                    rememberedDevice.address,
                ),
            ),
        )
        assertEquals(
            1,
            wirelessDetailText.count { it == activity.getString(R.string.current_selection) },
        )
        assertTrue(
            wirelessDetailText.indexOf(activity.getString(R.string.wireless_network_mode)) <
                wirelessDetailText.indexOf(activity.getString(R.string.automatic_connection)),
        )
        assertTrue(
            modeOption(
                refreshedRoot,
                activity.getString(R.string.fixed_head_unit_hotspot),
            ).isSelected,
        )
        assertFalse(
            modeOption(
                refreshedRoot,
                activity.getString(R.string.wifi_direct),
            ).isSelected,
        )

        val rootLayout = refreshedRoot as ViewGroup
        assertEquals(1, rootLayout.childCount)
        val columns = rootLayout.getChildAt(0) as ViewGroup
        assertEquals(2, columns.childCount)
        assertTrue(columns.getChildAt(0).width > 0)
        assertTrue(columns.getChildAt(1).width > columns.getChildAt(0).width)
        val networkMode = requireNotNull(
            findTextContaining(
                refreshedRoot,
                activity.getString(R.string.wireless_network_mode),
            ),
        )
        assertEquals(View.VISIBLE, networkMode.visibility)
        assertTrue(networkMode.width > 0)
        assertTrue(networkMode.height > 0)
        assertEquals(2, countPlainButtons(networkMode.parent as View))
        assertFalse(
            requireNotNull(
                findText(
                    refreshedRoot,
                    activity.getString(R.string.connect_selected_iphone),
                ),
            ).isEnabled,
        )

        requireNotNull(
            findText(refreshedRoot, activity.getString(R.string.forget_device)),
        ).performClick()
        val afterForgetRoot =
            activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        afterForgetRoot.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        afterForgetRoot.layout(0, 0, width, height)
        val afterForgetText = mutableListOf<String>()
        collectText(afterForgetRoot, afterForgetText)
        assertTrue(afterForgetText.contains(activity.getString(R.string.no_remembered_iphones)))
        assertFalse(afterForgetText.contains(rememberedDevice.name))

        modeOption(
            afterForgetRoot,
            activity.getString(R.string.wifi_direct),
        ).performClick()
        val wifiDirectRoot = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        wifiDirectRoot.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        wifiDirectRoot.layout(0, 0, width, height)
        val wifiDirectText = mutableListOf<String>()
        collectText(wifiDirectRoot, wifiDirectText)
        assertContains(
            activity,
            wifiDirectText,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
            R.string.current_selection,
            R.string.wifi_direct_persistent_description,
        )
        assertFalse(
            modeOption(
                wifiDirectRoot,
                activity.getString(R.string.fixed_head_unit_hotspot),
            ).isSelected,
        )
        assertTrue(
            modeOption(
                wifiDirectRoot,
                activity.getString(R.string.wifi_direct),
            ).isSelected,
        )
        assertFalse(wifiDirectText.contains(activity.getString(R.string.hotspot_ssid)))

        val displayText = openCategory(activity, R.string.settings_category_display)
        assertContains(
            activity,
            displayText,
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
        val iconSizePrefix = activity.getString(R.string.icon_text_size_summary, "")
            .substringBefore("·")
            .trim()
        assertTrue(displayText.any { it.contains(iconSizePrefix) })
        assertContains(
            activity,
            openCategory(activity, R.string.settings_category_audio),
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
        assertContains(
            activity,
            openCategory(activity, R.string.settings_category_diagnostics),
            R.string.manufacturer,
            R.string.model,
            R.string.oem_label,
            R.string.app_language,
            R.string.app_permissions,
            R.string.debug_logs,
            R.string.root_probe_run,
            R.string.goc_firmware_title,
            R.string.about_geekplay,
            R.string.save_diagnostic_report,
            R.string.exit_application,
        )
        activity.finish()
    }

    @Test
    fun rendersVehicleDataAsAnOrderedReadOnlyCategory() {
        val controller = Robolectric.buildActivity(
            GeekPlayActivity::class.java,
            Intent().putExtra("page", "settings"),
        ).setup()
        val activity = controller.get()
        val initialRoot = layout(activity)
        requireNotNull(
            findText(initialRoot, activity.getString(R.string.settings_category_vehicle)),
        ).performClick()

        val vehicleRoot = layout(activity)
        val visibleText = mutableListOf<String>().also { collectText(vehicleRoot, it) }
        assertContains(
            activity,
            visibleText,
            R.string.settings_category_vehicle,
            R.string.vehicle_data_overview,
            R.string.vehicle_data_active_warnings,
            R.string.vehicle_data_energy_range,
            R.string.vehicle_data_battery,
            R.string.vehicle_data_driving,
            R.string.vehicle_data_warnings,
            R.string.vehicle_data_tires,
            R.string.vehicle_data_body,
            R.string.vehicle_data_climate,
            R.string.vehicle_data_air_quality,
            R.string.vehicle_data_parking,
            R.string.vehicle_data_media,
            R.string.vehicle_data_energy_system,
            R.string.vehicle_data_bms_current,
            R.string.vehicle_value_unavailable,
        )
        assertTrue(
            visibleText.indexOf(activity.getString(R.string.settings_category_advanced)) <
                visibleText.indexOf(activity.getString(R.string.settings_category_vehicle)),
        )
        assertTrue(
            visibleText.indexOf(activity.getString(R.string.settings_category_vehicle)) <
                visibleText.indexOf(activity.getString(R.string.settings_category_display)),
        )
        assertTrue(
            visibleText.indexOf(activity.getString(R.string.vehicle_data_active_warnings)) <
                visibleText.indexOf(activity.getString(R.string.vehicle_data_energy_range)),
        )
        assertNoTruncatedText(vehicleRoot)
        saveScreenshot(vehicleRoot, "vehicle-data-top")

        val workspace = allViews(vehicleRoot).filterIsInstance<ScrollView>().single()
        workspace.scrollTo(0, workspace.getChildAt(0).height)
        saveScreenshot(vehicleRoot, "vehicle-data-bottom")

        controller.pause().stop().destroy()
    }

    private fun openCategory(activity: GeekPlayActivity, category: Int): List<String> {
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        requireNotNull(findText(root, activity.getString(category))).performClick()
        val refreshedRoot = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        refreshedRoot.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        refreshedRoot.layout(0, 0, 1920, 720)
        return mutableListOf<String>().also { collectText(refreshedRoot, it) }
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

    private fun countPlainButtons(view: View): Int {
        var count = if (view.javaClass == Button::class.java) 1 else 0
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                count += countPlainButtons(view.getChildAt(index))
            }
        }
        return count
    }

    private fun modeOption(root: View, title: String): View {
        val titleView = requireNotNull(findText(root, title))
        return requireNotNull(titleView.parent?.parent as? View)
    }

    private fun findTextContaining(view: View, text: String): TextView? {
        if (view is TextView && view.text.toString().contains(text)) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findTextContaining(view.getChildAt(index), text)?.let { return it }
            }
        }
        return null
    }

    private fun assertNoTruncatedText(root: View) {
        allViews(root).filterIsInstance<TextView>().forEach { view ->
            assertTrue("Zero text width: ${view.text}", view.width > 0)
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
    }

    private fun allViews(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) {
            repeat(view.childCount) { index -> addAll(allViews(view.getChildAt(index))) }
        }
    }

    private fun layout(activity: GeekPlayActivity): View =
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0).also {
            it.measure(
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            it.layout(0, 0, 1920, 720)
        }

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
