package com.shilapi.xcertplay

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.hardware.usb.UsbManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AudioOutputRoute
import com.shilapi.xcertplay.network.WirelessBluetoothDevice
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightSnapshot
import com.shilapi.xcertplay.vehicle.E01DaytimeRunningLightState
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GeekPlayWideSettingsLayoutTest {
    @Before
    fun setUpGkuiPlatform() {
        ShadowAlertDialog.reset()
        val application = RuntimeEnvironment.getApplication()
        installGkuiSystemApp(application)
        AirPlayPersistence.saveAppLanguage(application, AppLanguage.SIMPLIFIED_CHINESE)
        AirPlayPersistence.saveProjectionProtocolMode(
            application,
            ProjectionProtocolMode.BOTH,
        )
        AirPlayPersistence.saveWiredProjectionMode(application, WiredProjectionMode.BOTH)
        AirPlayPersistence.saveWirelessEnabled(application, false)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARPLAY,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(application, "")
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(application, "")
        application.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("wireless_carplay_devices")
            .remove("wireless_carlife_devices")
            .commit()
    }

    @After
    fun tearDownGkuiPlatform() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
    }

    @Test
    fun defaultLaunchOpensMinimalConnectionPageWithoutBluetoothDevice() {
        ShadowBuild.setProduct("GKUI")
        AirPlayPersistence.saveWiredEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWiredProjectionMode(
            RuntimeEnvironment.getApplication(),
            WiredProjectionMode.BOTH,
        )
        AirPlayPersistence.saveWirelessEnabled(RuntimeEnvironment.getApplication(), true)
        AirPlayPersistence.saveWirelessBluetoothAddress(RuntimeEnvironment.getApplication(), "")
        AirPlayPersistence.saveWirelessHotspotMode(
            RuntimeEnvironment.getApplication(),
            WirelessHotspotMode.WIFI_P2P,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertContains(
            activity,
            visibleText,
            R.string.settings_category_carplay,
            R.string.settings_category_advanced,
            R.string.settings_category_display,
            R.string.settings_category_audio,
            R.string.settings_category_diagnostics,
            R.string.wired_projection_title,
            R.string.wired_projection_mode,
            R.string.wired_projection_mode_both,
            R.string.wired_projection_mode_carplay,
            R.string.wired_projection_mode_carlife,
            R.string.wireless_projection_title,
            R.string.wireless_projection_mode,
            R.string.wireless_projection_mode_carplay,
            R.string.wireless_projection_mode_carlife,
            R.string.wired_waiting_for_iphone,
            R.string.wired_connect_instruction,
            R.string.connect_iphone_to_vehicle_bluetooth,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        val wirelessSettings = requireNotNull(
            findViewWithContentDescription(
                root,
                activity.getString(R.string.wireless_settings),
            ),
        )
        val expectedActionSize =
            (56 * activity.resources.displayMetrics.density).toInt()
        assertEquals(expectedActionSize, wirelessSettings.width)
        assertEquals(expectedActionSize, wirelessSettings.height)
        assertEquals(
            1,
            visibleText.count { it == activity.getString(R.string.settings_category_carplay) },
        )
        assertFalse(visibleText.contains(activity.getString(R.string.connect_selected_iphone)))
        assertFalse(visibleText.contains(activity.getString(R.string.choose_iphone)))
        assertFalse(visibleText.contains(activity.getString(R.string.app_name)))
        val body = (root as ViewGroup).getChildAt(0) as ViewGroup
        val navigation = body.getChildAt(0) as ViewGroup
        val workspace = body.getChildAt(1) as ViewGroup
        val workspaceContent = workspace.getChildAt(0) as ViewGroup
        assertSettingsNavigationGeometry(activity, root, expectedScreenWidthDp = 1920)
        assertEquals(1, navigation.childCount)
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
        val modeControl = requireNotNull(
            findText(root, activity.getString(R.string.wired_projection_mode_both)),
        )
        assertTrue(globalBounds(wiredPrompt).top > globalBounds(modeControl).bottom)
        saveScreenshot(root, "connection-no-bluetooth-iphone")
        activity.finish()
    }

    @Test
    fun protocolModeIsConfiguredInSystemAndCarLifeOnlyShapesConnectionPage() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, false)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        assertFalse(
            visibleText(layoutRoot(activity))
                .contains(activity.getString(R.string.projection_protocols)),
        )

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertContains(
            activity,
            systemText,
            R.string.projection_protocols,
            R.string.projection_protocol_mode_carplay_only,
            R.string.projection_protocol_mode_carlife_only,
            R.string.projection_protocol_mode_both,
            R.string.projection_protocol_mode_description,
        )
        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.projection_protocol_mode_carlife_only),
            ),
        ).performClick()

        assertEquals(
            ProjectionProtocolMode.CARLIFE_ONLY,
            AirPlayPersistence.loadProjectionProtocolMode(application),
        )
        openCategory(activity, R.string.settings_category_carplay)
        val connectionRoot = layoutRoot(activity)
        val connectionText = visibleText(connectionRoot)
        assertContains(
            activity,
            connectionText,
            R.string.wired_carlife_title,
            R.string.wireless_carlife_title,
            R.string.wired_waiting_for_carlife,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        assertFalse(connectionText.contains(activity.getString(R.string.wired_projection_mode)))
        assertFalse(connectionText.contains(activity.getString(R.string.wireless_projection_mode)))
        assertFalse(connectionText.contains(activity.getString(R.string.wired_carplay_title)))
        assertFalse(connectionText.contains(activity.getString(R.string.wireless_carplay_title)))
        assertNoTruncatedText(connectionRoot)
        saveScreenshot(connectionRoot, "connection-carlife-only")
        activity.finish()
    }

    @Test
    fun systemSettingsShowsManualUpdateEntryWithoutAutomaticNetworkAccess() {
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)

        assertContains(
            activity,
            systemText,
            R.string.software_update,
            R.string.software_update_installed_version,
            R.string.software_update_not_configured,
            R.string.software_update_check,
        )
        val checkButton = requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.software_update_check),
            ),
        )
        assertFalse(checkButton.isEnabled)
        activity.finish()
    }

    @Test
    fun carPlayOnlyRestoresProtocolSpecificConnectionPage() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveProjectionProtocolMode(
            application,
            ProjectionProtocolMode.CARPLAY_ONLY,
        )
        AirPlayPersistence.saveWirelessEnabled(application, true)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())

        val root = layoutRoot(activity)
        val text = visibleText(root)
        assertContains(
            activity,
            text,
            R.string.wired_carplay_title,
            R.string.wireless_carplay_title,
            R.string.wired_waiting_for_carplay,
            R.string.connect_iphone_to_vehicle_bluetooth,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        assertFalse(text.contains(activity.getString(R.string.wired_projection_mode)))
        assertFalse(text.contains(activity.getString(R.string.wireless_projection_mode)))
        assertFalse(text.contains(activity.getString(R.string.wired_carlife_title)))
        assertFalse(text.contains(activity.getString(R.string.wireless_carlife_title)))
        assertNoTruncatedText(root)
        saveScreenshot(root, "connection-carplay-only")
        activity.finish()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun carPlayOnlyConnectionPageRemainsReadableOnCompactDisplay() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveProjectionProtocolMode(
            application,
            ProjectionProtocolMode.CARPLAY_ONLY,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())
        val root = layoutRoot(activity, width = 800, height = 480)

        assertNoTruncatedText(root)
        saveScreenshot(root, "connection-compact-carplay-only", width = 800, height = 480)
        activity.finish()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun compactConnectionPageKeepsTheTwoMethodsReadable() {
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())
        val root = layoutRoot(activity, width = 800, height = 480)

        assertNoTruncatedText(root)
        assertFalse(visibleText(root).contains(activity.getString(R.string.connect_when_open)))
        assertFalse(visibleText(root).contains(activity.getString(R.string.open_after_car_starts)))
        saveScreenshot(root, "connection-compact-wired", width = 800, height = 480)

        val body = (root as ViewGroup).getChildAt(0) as ViewGroup
        val workspace = body.getChildAt(1) as ScrollView
        val wirelessTitle = requireNotNull(
            findText(root, activity.getString(R.string.wireless_projection_title)),
        )
        val position = Rect()
        wirelessTitle.getDrawingRect(position)
        workspace.offsetDescendantRectToMyCoords(wirelessTitle, position)
        workspace.scrollTo(0, position.top - 24)
        layoutAtTestViewport(root, width = 800, height = 480)

        assertFullyVisible(wirelessTitle)
        assertFullyVisible(
            requireNotNull(
                findViewWithContentDescription(
                    root,
                    activity.getString(R.string.wireless_settings),
                ),
            ),
        )
        saveScreenshot(root, "connection-compact-wireless", width = 800, height = 480)
        activity.finish()
    }

    @Test
    fun wiredModeSelectorPersistsAndUpdatesAllowedPhonePrompt() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWiredEnabled(application, true)
        AirPlayPersistence.saveWiredProjectionMode(application, WiredProjectionMode.BOTH)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.wired_projection_mode_carplay),
            ),
        ).performClick()

        assertEquals(
            WiredProjectionMode.CARPLAY_ONLY,
            AirPlayPersistence.loadWiredProjectionMode(application),
        )
        val visibleText = visibleText(layoutRoot(activity))
        assertTrue(visibleText.contains(activity.getString(R.string.wired_waiting_for_carplay)))
        assertFalse(visibleText.contains(activity.getString(R.string.wired_waiting_for_iphone)))
        saveScreenshot(layoutRoot(activity), "connection-wired-carplay-only")
        activity.finish()
    }

    @Test
    fun carLifeOnlySelectorPersistsAndManualConnectWaitsForPhone() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWiredEnabled(application, true)
        AirPlayPersistence.saveWirelessEnabled(application, false)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.wired_projection_mode_carlife),
            ),
        ).performClick()

        assertEquals(
            WiredProjectionMode.CARLIFE_ONLY,
            AirPlayPersistence.loadWiredProjectionMode(application),
        )
        assertTrue(
            visibleText(layoutRoot(activity))
                .contains(activity.getString(R.string.wired_waiting_for_carlife)),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "openProjection",
            ReflectionHelpers.ClassParameter.from(
                CarPlayLaunchMode::class.java,
                CarPlayLaunchMode.WIRED,
            ),
        )
        assertNull(shadowOf(activity).nextStartedActivity)
        saveScreenshot(layoutRoot(activity), "connection-wired-carlife-only")
        activity.finish()
    }

    @Test
    fun wirelessCarLifeModeUsesSharedSwitchAndAutoLaunchesWithoutUsb() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, false)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARPLAY,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val title = activity.getString(R.string.wireless_projection_title)

        requireNotNull(
            findText(
                layoutRoot(activity),
                activity.getString(R.string.wireless_projection_mode_carlife),
            ),
        ).performClick()

        assertFalse(AirPlayPersistence.loadWirelessEnabled(application))
        assertEquals(
            WirelessProjectionMode.CARLIFE,
            AirPlayPersistence.loadWirelessProjectionMode(application),
        )
        assertEquals(
            1,
            visibleText(layoutRoot(activity)).count {
                it == activity.getString(R.string.wireless_projection_mode_carlife)
            },
        )
        assertTrue(
            visibleText(layoutRoot(activity))
                .contains(activity.getString(R.string.common_disabled)),
        )
        assertTrue(
            visibleText(layoutRoot(activity))
                .none { it == activity.getString(R.string.connect_selected_iphone) },
        )
        assertContains(
            activity,
            visibleText(layoutRoot(activity)),
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
        )
        assertFalse(
            visibleText(layoutRoot(activity)).contains(
                activity.getString(R.string.connect_android_phone_to_vehicle_bluetooth),
            ),
        )
        assertNull(
            findViewWithContentDescription(
                layoutRoot(activity),
                activity.getString(R.string.wireless_settings),
            ),
        )
        saveScreenshot(layoutRoot(activity), "connection-wireless-carlife-mode")

        val wirelessSwitch = requireNotNull(findSwitch(layoutRoot(activity), title))
        assertFalse(wirelessSwitch.isChecked)
        wirelessSwitch.performClick()

        assertTrue(AirPlayPersistence.loadWirelessEnabled(application))
        val launch = shadowOf(activity).nextStartedActivity
        assertEquals(CarLifeHostActivity::class.java.name, launch.component?.className)
        assertFalse(launch.hasExtra(UsbManager.EXTRA_DEVICE))
        activity.finish()
    }

    @Test
    fun carLifeWifiDirectRequiresPhoneSelectionAndExplicitConnect() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.WIFI_P2P,
        )
        AirPlayPersistence.saveWirelessBluetoothAddress(application, "")
        val phone = WirelessBluetoothDevice(
            "AA:BB:CC:DD:EE:02",
            "Honor Phone",
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        assertNull(shadowOf(activity).nextStartedActivity)

        setWirelessCandidates(activity, listOf(phone))
        val root = layoutRoot(activity)
        val text = visibleText(root)

        assertContains(
            activity,
            text,
            R.string.fixed_head_unit_hotspot,
            R.string.wifi_direct,
            R.string.connect_selected_android_phone,
        )
        assertTrue(text.contains(phone.name))
        assertFalse(text.contains(activity.getString(R.string.wireless_carlife_hotspot_instruction)))
        assertNoTruncatedText(root)
        saveScreenshot(root, "connection-wireless-carlife-wifi-direct")

        requireNotNull(
            findText(root, activity.getString(R.string.connect_selected_android_phone)),
        ).performClick()

        assertEquals(
            phone.address,
            AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(application),
        )
        assertEquals("", AirPlayPersistence.loadWirelessBluetoothAddress(application))
        assertEquals(
            CarLifeHostActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
        activity.finish()
    }

    @Test
    fun enabledCarLifeModeAutoStartsDiscoveryOnColdLaunch() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )

        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val launch = shadowOf(activity).nextStartedActivity
        assertEquals(CarLifeHostActivity::class.java.name, launch.component?.className)
        assertFalse(launch.hasExtra(UsbManager.EXTRA_DEVICE))
        activity.finish()
    }

    @Test
    fun carLifeModeCannotResolveToWirelessCarPlay() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveWirelessBluetoothAddress(
            application,
            "AA:BB:CC:DD:EE:01",
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).create().get()

        val launchMode = ReflectionHelpers.callInstanceMethod<CarPlayLaunchMode>(
            activity,
            "currentLaunchMode",
        )

        assertFalse(launchMode == CarPlayLaunchMode.WIRELESS)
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
            findSwitch(root, activity.getString(R.string.wireless_projection_title)),
        )

        assertFalse(text.contains(activity.getString(R.string.wireless_bluetooth_unavailable)))
        assertTrue(wirelessSwitch.isEnabled)
        assertTrue(wirelessSwitch.isChecked)
        assertEquals(1, text.count { it == activity.getString(R.string.wifi_direct) })
        assertEquals(1, text.count { it == activity.getString(R.string.fixed_head_unit_hotspot) })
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
            findViewWithContentDescription(
                layoutRoot(activity),
                activity.getString(R.string.wireless_settings),
            ),
        ).performClick()
        val root = layoutRoot(activity)
        val text = visibleText(root)

        assertContains(
            activity,
            text,
            R.string.manual_user_hotspot_description,
            R.string.open_network_settings,
            R.string.edit_hotspot_information,
        )
        assertFalse(text.contains(activity.getString(R.string.hotspot_ssid)))
        assertFalse(text.contains(activity.getString(R.string.hotspot_password)))
        assertFalse(text.any { it.contains("channel", ignoreCase = true) || it.contains("信道") })
        assertFalse(text.contains(activity.getString(R.string.head_unit_hotspot_detecting)))
        saveScreenshot(root, "wireless-manual-head-unit-hotspot")
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        activity.finish()
    }

    @Test
    fun nonGkuiHeadUnitHotspotSelectionUsesPrefilledDialogAndConfirmsAtomically() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        AirPlayPersistence.saveManualHotspotSsid(application, "Saved vehicle Wi-Fi")
        AirPlayPersistence.saveManualHotspotPassphrase(application, "saved-pass")
        AirPlayPersistence.saveManualHotspotBand(application, ManualHotspotBand.GHZ_5)
        AirPlayPersistence.saveManualHotspotChannel(application, 149)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.fixed_head_unit_hotspot)),
        ).performClick()

        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertTrue(dialog.isShowing)
        val dialogRoot = requireNotNull(dialog.window).decorView
        val ssid = requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_ssid)),
        )
        val passphrase = requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_password)),
        )
        assertEquals("Saved vehicle Wi-Fi", ssid.text.toString())
        assertEquals("saved-pass", passphrase.text.toString())
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        assertEquals(
            android.provider.Settings.ACTION_WIRELESS_SETTINGS,
            shadowOf(activity).nextStartedActivity.action,
        )
        assertTrue(dialog.isShowing)
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )

        ssid.setText("Updated vehicle Wi-Fi")
        passphrase.setText("updated-pass")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

        assertFalse(dialog.isShowing)
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )
        assertEquals(
            "Updated vehicle Wi-Fi",
            AirPlayPersistence.loadManualHotspotSsid(application),
        )
        assertEquals("updated-pass", AirPlayPersistence.loadManualHotspotPassphrase(application))
        assertEquals(
            ManualHotspotSecurity.WPA2,
            AirPlayPersistence.loadManualHotspotSecurity(application),
        )
        assertEquals(ManualHotspotBand.AUTO, AirPlayPersistence.loadManualHotspotBand(application))
        assertEquals(0, AirPlayPersistence.loadManualHotspotChannel(application))

        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.fixed_head_unit_hotspot)),
        ).performClick()
        val editDialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        val editRoot = requireNotNull(editDialog.window).decorView
        assertEquals(
            "Updated vehicle Wi-Fi",
            requireNotNull(
                findEditText(editRoot, activity.getString(R.string.hotspot_ssid)),
            ).text.toString(),
        )
        editDialog.dismiss()
        activity.finish()
    }

    @Test
    fun cancellingNonGkuiHotspotDialogPreservesModeAndCredentials() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        AirPlayPersistence.saveManualHotspotSsid(application, "Original Wi-Fi")
        AirPlayPersistence.saveManualHotspotPassphrase(application, "original-pass")
        AirPlayPersistence.saveManualHotspotBand(application, ManualHotspotBand.GHZ_5)
        AirPlayPersistence.saveManualHotspotChannel(application, 149)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.fixed_head_unit_hotspot)),
        ).performClick()
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        val dialogRoot = requireNotNull(dialog.window).decorView
        requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_ssid)),
        ).setText("Discarded Wi-Fi")
        requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_password)),
        ).setText("discarded-pass")
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()

        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )
        assertEquals("Original Wi-Fi", AirPlayPersistence.loadManualHotspotSsid(application))
        assertEquals("original-pass", AirPlayPersistence.loadManualHotspotPassphrase(application))
        assertEquals(ManualHotspotBand.GHZ_5, AirPlayPersistence.loadManualHotspotBand(application))
        assertEquals(149, AirPlayPersistence.loadManualHotspotChannel(application))
        activity.finish()
    }

    @Test
    fun invalidNonGkuiHotspotCredentialsDoNotSwitchMode() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        AirPlayPersistence.saveManualHotspotSsid(application, "")
        AirPlayPersistence.saveManualHotspotPassphrase(application, "")
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.fixed_head_unit_hotspot)),
        ).performClick()
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        val dialogRoot = requireNotNull(dialog.window).decorView
        val ssid = requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_ssid)),
        )
        val passphrase = requireNotNull(
            findEditText(dialogRoot, activity.getString(R.string.hotspot_password)),
        )

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertTrue(dialog.isShowing)
        assertEquals(activity.getString(R.string.hotspot_name_required), ssid.error.toString())
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )

        ssid.setText("Vehicle Wi-Fi")
        passphrase.setText("short")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertTrue(dialog.isShowing)
        assertEquals(
            activity.getString(R.string.hotspot_password_invalid_length),
            passphrase.error.toString(),
        )
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )
        dialog.dismiss()
        activity.finish()
    }

    @Test
    fun gkuiHeadUnitHotspotSelectionDoesNotRequestManualCredentials() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        requireNotNull(
            findText(layoutRoot(activity), activity.getString(R.string.fixed_head_unit_hotspot)),
        ).performClick()

        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            AirPlayPersistence.loadWirelessHotspotMode(application),
        )
        activity.finish()
    }

    @Test
    fun nonGkuiSettingsUseCompactAudioRowsWithoutOemControls() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        openCategory(activity, R.string.settings_category_audio)
        val audioText = openSubpage(activity, R.string.audio_advanced)
        assertTrue(
            audioText.contains(activity.getString(R.string.projection_audio_output_channels)),
        )
        assertTrue(audioText.contains(activity.getString(R.string.carplay_phone_audio)))
        assertTrue(audioText.contains(activity.getString(R.string.carplay_media_tuning)))
        assertTrue(audioText.contains(activity.getString(R.string.media_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.phone_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.assistant_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.navigation_channel)))
        assertTrue(
            listOf(
                AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
                AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
                AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
                AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE,
            ).all { streamType ->
                audioText.contains(
                    activity.getString(R.string.navigation_stream_option, streamType),
                )
            },
        )
        assertFalse(audioText.contains("0"))
        assertFalse(audioText.contains("18"))
        assertFalse(audioText.contains(activity.getString(R.string.audio_output_preview)))
        saveScreenshot(layoutRoot(activity), "audio-standard-android")

        val drivingText = openCategory(activity, R.string.settings_category_advanced)
        assertFalse(drivingText.contains(activity.getString(R.string.steering_wheel_siri)))
        assertContains(
            activity,
            drivingText,
            R.string.hud_navigation,
            R.string.hud_navigation_description,
        )
        assertTrue(
            drivingText.any {
                it.contains(activity.getString(R.string.steering_wheel_siri_command))
            },
        )
        saveScreenshot(layoutRoot(activity), "driving-standard-android")

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertFalse(systemText.contains(activity.getString(R.string.root_probe_run)))
        activity.finish()
    }

    @Test
    fun gkuiDaytimeRunningLightControlRequiresReadbackAndAccGate() {
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        ReflectionHelpers.setField(activity, "daytimeRunningLightProbeCompleted", true)

        val unavailableText = openCategory(activity, R.string.settings_category_advanced)
        assertFalse(
            unavailableText.contains(activity.getString(R.string.daytime_running_lights)),
        )

        ReflectionHelpers.setField(
            activity,
            "daytimeRunningLightSnapshot",
            E01DaytimeRunningLightSnapshot(
                state = E01DaytimeRunningLightState.OFF,
                accState = 1,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        val blockedSwitch = requireNotNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.daytime_running_lights),
            ),
        )
        assertFalse(blockedSwitch.isEnabled)
        assertFalse(blockedSwitch.isChecked)
        assertTrue(
            visibleText(layoutRoot(activity)).contains(
                activity.getString(R.string.daytime_running_lights_acc_required),
            ),
        )

        ReflectionHelpers.setField(
            activity,
            "daytimeRunningLightSnapshot",
            E01DaytimeRunningLightSnapshot(
                state = E01DaytimeRunningLightState.ON,
                accState = 2,
            ),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        val enabledSwitch = requireNotNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.daytime_running_lights),
            ),
        )
        assertTrue(enabledSwitch.isEnabled)
        assertTrue(enabledSwitch.isChecked)
        assertTrue(
            visibleText(layoutRoot(activity)).contains(
                activity.getString(R.string.daytime_running_lights_description),
            ),
        )
        saveScreenshot(layoutRoot(activity), "driving-gkui-daytime-running-lights")
        activity.finish()
    }

    @Test
    fun gkuiNavigationDuckingControlUsesSystemSetting() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveNavigationAudioDuckingEnabled(application, false)
        Settings.System.putInt(
            application.contentResolver,
            NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            NavigationAudioDuckingSettings.DIRECT_MIXING,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        val audioText = openCategory(activity, R.string.settings_category_audio)
        assertTrue(
            audioText.contains(
                activity.getString(R.string.navigation_ducking_description_gkui),
            ),
        )
        val control = requireNotNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.navigation_ducking),
            ),
        )
        assertFalse(control.isChecked)

        control.isChecked = true

        assertEquals(
            NavigationAudioDuckingSettings.AUTO_MIXING,
            Settings.System.getInt(
                application.contentResolver,
                NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            ),
        )
        assertFalse(AirPlayPersistence.loadNavigationAudioDuckingEnabled(application))
        captureSetting(activity, R.string.navigation_ducking, "audio-gkui-navigation-mix")
        activity.finish()
    }

    @Test
    @Config(sdk = [23], qualifiers = "w1920dp-h720dp-land")
    fun api23NonGkuiSettingsUseCompactAudioRowsWithoutOemControls() {
        removeGkuiSystemApp(RuntimeEnvironment.getApplication())
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        openCategory(activity, R.string.settings_category_audio)
        val audioText = openSubpage(activity, R.string.audio_advanced)
        assertTrue(
            audioText.contains(activity.getString(R.string.projection_audio_output_channels)),
        )
        assertTrue(audioText.contains(activity.getString(R.string.carplay_phone_audio)))
        assertTrue(audioText.contains(activity.getString(R.string.carplay_media_tuning)))
        assertTrue(audioText.contains(activity.getString(R.string.media_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.phone_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.assistant_output_channel)))
        assertTrue(audioText.contains(activity.getString(R.string.navigation_channel)))
        assertFalse(audioText.contains("0"))
        assertFalse(audioText.contains("18"))

        val drivingText = openCategory(activity, R.string.settings_category_advanced)
        assertFalse(drivingText.contains(activity.getString(R.string.steering_wheel_siri)))

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertFalse(systemText.contains(activity.getString(R.string.root_probe_run)))
        activity.finish()
    }

    @Test
    fun mediaAndPhoneAudioTransportChoicesAreExposed() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveMediaAudioTransport(application, AudioTransportMode.CARPLAY)
        AirPlayPersistence.savePhoneAudioTransport(application, AudioTransportMode.CARPLAY)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        val audioText = openCategory(activity, R.string.settings_category_audio)

        assertTrue(audioText.contains(activity.getString(R.string.carplay_audio_transport)))
        assertTrue(
            audioText.any {
                it.contains(activity.getString(R.string.media_audio_transport))
            },
        )
        assertTrue(
            audioText.any {
                it.contains(activity.getString(R.string.phone_audio_transport))
            },
        )
        assertTrue(audioText.contains(activity.getString(R.string.audio_transport_description)))
        saveScreenshot(layoutRoot(activity), "audio-transport-settings")

        clickSettingRow(
            layoutRoot(activity),
            activity.getString(
                R.string.choice_summary,
                activity.getString(R.string.media_audio_transport),
                activity.getString(R.string.audio_transport_carplay),
            ),
        )
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(
            listOf(
                activity.getString(R.string.audio_transport_carplay),
                activity.getString(R.string.audio_transport_bluetooth),
            ),
            (0 until dialog.listView.adapter.count).map { index ->
                dialog.listView.adapter.getItem(index).toString()
            },
        )
        dialog.dismiss()
        activity.finish()
    }

    @Test
    fun audioStreamDialogsRequireSaveAndRestoreEachDefault() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveMediaAudioStreamType(
            application,
            AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
        )
        AirPlayPersistence.savePhoneAudioStreamType(
            application,
            AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
        )
        AirPlayPersistence.saveAssistantAudioStreamType(
            application,
            AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
        )
        AirPlayPersistence.saveNavigationAudioStreamType(
            application,
            AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        openCategory(activity, R.string.settings_category_audio)
        openSubpage(activity, R.string.audio_advanced)

        data class Route(
            val title: Int,
            val selectedStreamType: Int,
            val defaultStreamType: Int,
            val load: () -> Int,
        )

        val routes = listOf(
            Route(
                R.string.media_output_channel,
                4,
                AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
            ) { AirPlayPersistence.loadMediaAudioStreamType(application) },
            Route(
                R.string.phone_output_channel,
                7,
                AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
            ) { AirPlayPersistence.loadPhoneAudioStreamType(application) },
            Route(
                R.string.assistant_output_channel,
                8,
                AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
            ) { AirPlayPersistence.loadAssistantAudioStreamType(application) },
            Route(
                R.string.navigation_channel,
                11,
                AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE,
            ) { AirPlayPersistence.loadNavigationAudioStreamType(application) },
        )

        routes.forEachIndexed { index, route ->
            clickSettingRow(layoutRoot(activity), activity.getString(route.title))
            val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
            val dialogRoot = requireNotNull(dialog.window).decorView
            AudioOutputRoute.selectableStreamTypes.forEach { streamType ->
                requireNotNull(findText(dialogRoot, streamType.toString()))
            }
            val previewButton = requireNotNull(
                findText(dialogRoot, activity.getString(R.string.audio_output_preview)),
            )
            requireNotNull(
                findText(dialogRoot, activity.getString(R.string.audio_output_restore_default)),
            )
            val selectedButton =
                requireNotNull(findText(dialogRoot, route.selectedStreamType.toString()))
            selectedButton.performClick()
            assertEquals(route.defaultStreamType, route.load())
            if (index == 0) {
                val dialogContent = requireNotNull(selectedButton.parent?.parent as? View)
                dialogContent.measure(
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.AT_MOST),
                )
                dialogContent.layout(0, 0, 720, dialogContent.measuredHeight)
                saveScreenshot(
                    dialogContent,
                    "audio-stream-dialog",
                    width = 720,
                    height = dialogContent.measuredHeight,
                )
                previewButton.performClick()
                assertTrue(dialog.isShowing)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

            assertEquals(route.selectedStreamType, route.load())
            assertTrue(
                visibleText(layoutRoot(activity)).contains(
                    activity.getString(
                        R.string.navigation_stream_option,
                        route.selectedStreamType,
                    ),
                ),
            )
        }

        val phone = routes[1]
        clickSettingRow(layoutRoot(activity), activity.getString(phone.title))
        val cancelDialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        requireNotNull(
            findText(requireNotNull(cancelDialog.window).decorView, "12"),
        ).performClick()
        cancelDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals(phone.selectedStreamType, phone.load())

        routes.forEach { route ->
            clickSettingRow(layoutRoot(activity), activity.getString(route.title))
            val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
            requireNotNull(
                findText(
                    requireNotNull(dialog.window).decorView,
                    activity.getString(R.string.audio_output_restore_default),
                ),
            ).performClick()
            assertEquals(route.selectedStreamType, route.load())
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertEquals(route.defaultStreamType, route.load())
        }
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
    @Config(sdk = [33], qualifiers = "w1920dp-h720dp-land")
    fun carLifeDirectContinuesThroughBluetoothAndWifiPermissions() {
        val application = RuntimeEnvironment.getApplication()
        removeGkuiSystemApp(application)
        shadowOf(application).denyPermissions(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES,
        )
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.WIFI_P2P,
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            application,
            "AA:BB:CC:DD:EE:02",
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openWirelessCarLife")
        val bluetoothRequest = requireNotNull(shadowOf(activity).lastRequestedPermission)
        assertArrayEquals(
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
            bluetoothRequest.requestedPermissions,
        )
        assertEquals(
            "android.content.pm.action.REQUEST_PERMISSIONS",
            shadowOf(activity).nextStartedActivity.action,
        )

        shadowOf(application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        activity.onRequestPermissionsResult(
            bluetoothRequest.requestCode,
            bluetoothRequest.requestedPermissions,
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val wifiRequest = requireNotNull(shadowOf(activity).lastRequestedPermission)
        assertArrayEquals(
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES),
            wifiRequest.requestedPermissions,
        )
        assertNull(shadowOf(activity).nextStartedActivity)

        shadowOf(application).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
        assertTrue(
            WirelessWifiPermissions.hasRequired(activity, WirelessHotspotMode.WIFI_P2P),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openWirelessCarLife")
        assertEquals(
            CarLifeHostActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className,
        )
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
    fun settingsInformationArchitectureKeepsMainCategoriesFocused() {
        ShadowBuild.setProduct("GKUI")
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("xcertplay_airplay", 0)
            .edit()
            .remove("carplay_vehicle_name")
            .commit()
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())

        val connectionText = visibleText(layoutRoot(activity))
        assertFalse(connectionText.contains(activity.getString(R.string.connect_when_open)))
        assertFalse(connectionText.contains(activity.getString(R.string.open_after_car_starts)))
        assertFalse(connectionText.contains(activity.getString(R.string.startup_behavior)))
        assertNull(findText(layoutRoot(activity), activity.getString(R.string.wireless_settings)))
        assertFullyVisible(
            requireNotNull(
                findViewWithContentDescription(
                    layoutRoot(activity),
                    activity.getString(R.string.wireless_settings),
                ),
            ),
        )
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-connection")

        val displayText = openCategory(activity, R.string.settings_category_display)
        assertContains(
            activity,
            displayText,
            R.string.projection_window,
            R.string.carplay_display,
            R.string.carplay_theme_mode,
            R.string.carplay_theme_auto,
            R.string.resolution,
            R.string.frame_rate,
            R.string.efficient_video,
            R.string.system_bars,
            R.string.system_bars_hide_both,
            R.string.display_calibration,
        )
        assertFalse(displayText.contains(activity.getString(R.string.physical_size_basis)))
        assertFalse(displayText.contains(activity.getString(R.string.safe_area)))
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-display")

        val calibrationText = openSubpage(activity, R.string.display_calibration)
        assertContains(
            activity,
            calibrationText,
            R.string.physical_size_basis,
            R.string.physical_length,
            R.string.draw_outside_safe_area,
            R.string.safe_area,
            R.string.reset_safe_area,
        )
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-display-calibration")

        val audioText = openCategory(activity, R.string.settings_category_audio)
        assertContains(
            activity,
            audioText,
            R.string.projection_navigation_audio,
            R.string.carplay_audio_transport,
            R.string.media_audio_transport,
            R.string.phone_audio_transport,
            R.string.navigation_ducking,
            R.string.audio_advanced,
        )
        assertFalse(audioText.contains(activity.getString(R.string.audio_output_channels)))
        assertFalse(audioText.contains(activity.getString(R.string.main_media_audio_buffer)))
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-audio")

        val advancedAudioText = openSubpage(activity, R.string.audio_advanced)
        assertContains(
            activity,
            advancedAudioText,
            R.string.projection_audio_output_channels,
            R.string.carplay_phone_audio,
            R.string.carplay_media_tuning,
            R.string.media_output_channel,
            R.string.phone_output_channel,
            R.string.assistant_output_channel,
            R.string.navigation_channel,
            R.string.main_media_audio_buffer,
        )
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-advanced-audio")

        val drivingText = openCategory(activity, R.string.settings_category_advanced)
        assertContains(
            activity,
            drivingText,
            R.string.carplay_controls,
            R.string.projection_integration,
            R.string.steering_wheel_siri,
            R.string.right_hand_drive,
            R.string.hud_navigation,
            R.string.report_location_to_iphone,
            R.string.steering_wheel_controls,
            R.string.steering_wheel_siri_command,
            R.string.steering_wheel_reset,
        )
        assertFalse(drivingText.contains(activity.getString(R.string.gps_status_description)))
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-driving")

        val systemText = openCategory(activity, R.string.settings_category_diagnostics)
        assertContains(
            activity,
            systemText,
            R.string.projection_protocols,
            R.string.projection_protocol_mode_carplay_only,
            R.string.projection_protocol_mode_carlife_only,
            R.string.projection_protocol_mode_both,
            R.string.head_info_title,
            R.string.carplay_identity,
            R.string.diagnostics_maintenance,
            R.string.startup_behavior,
            R.string.connect_when_open,
            R.string.open_after_car_starts,
            R.string.app_language,
            R.string.app_permissions,
            R.string.about_geekplay,
            R.string.exit_application,
        )
        assertFalse(systemText.contains(activity.getString(R.string.manufacturer)))
        assertFalse(systemText.contains(activity.getString(R.string.media_metrics)))
        assertFalse(systemText.contains(activity.getString(R.string.save_diagnostic_report)))
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-system")

        val identityText = openSubpage(activity, R.string.carplay_identity)
        assertContains(
            activity,
            identityText,
            R.string.carplay_vehicle_name,
            R.string.carplay_vehicle_icon,
            R.string.choose_image,
            R.string.default_icon,
        )
        assertFalse(identityText.contains(activity.getString(R.string.manufacturer)))
        assertFalse(identityText.contains(activity.getString(R.string.model)))
        val vehicleName = allViews(layoutRoot(activity)).filterIsInstance<EditText>().single()
        assertEquals("GEELY", vehicleName.text.toString())
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-carplay-vehicle-appearance")
        vehicleName.setText("Family Car")
        assertEquals("Family Car", AirPlayPersistence.loadCarPlayVehicleName(activity))

        openCategory(activity, R.string.settings_category_diagnostics)
        val diagnosticsText = openSubpage(activity, R.string.diagnostics_maintenance)
        assertContains(
            activity,
            diagnosticsText,
            R.string.carplay_diagnostics,
            R.string.head_unit_diagnostics,
            R.string.media_metrics,
            R.string.audio_diagnostics,
            R.string.root_probe_run,
            R.string.save_diagnostic_report,
        )
        assertNoTruncatedText(layoutRoot(activity))
        saveScreenshot(layoutRoot(activity), "settings-diagnostics-maintenance")
        captureSetting(activity, R.string.media_metrics, "migration-diagnostics")
        activity.finish()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun compactSettingsOwnershipPagesRemainReadable() {
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())

        listOf(
            R.string.settings_category_advanced to "settings-compact-driving",
            R.string.settings_category_display to "settings-compact-display",
            R.string.settings_category_audio to "settings-compact-audio",
            R.string.settings_category_diagnostics to "settings-compact-system",
        ).forEach { (category, screenshotName) ->
            openCategory(activity, category)
            val root = layoutRoot(activity, width = 800, height = 480)
            assertSettingsNavigationGeometry(activity, root, expectedScreenWidthDp = 800)
            assertNoTruncatedText(root)
            saveScreenshot(root, screenshotName, width = 800, height = 480)
        }

        openCategory(activity, R.string.settings_category_display)
        openSubpage(activity, R.string.display_calibration)
        layoutRoot(activity, width = 800, height = 480).also { root ->
            assertNoTruncatedText(root)
            saveScreenshot(
                root,
                "settings-compact-display-calibration",
                width = 800,
                height = 480,
            )
        }

        openCategory(activity, R.string.settings_category_audio)
        openSubpage(activity, R.string.audio_advanced)
        layoutRoot(activity, width = 800, height = 480).also { root ->
            assertNoTruncatedText(root)
            saveScreenshot(
                root,
                "settings-compact-advanced-audio",
                width = 800,
                height = 480,
            )
        }
        activity.finish()
    }

    @Test
    @Config(sdk = [28], qualifiers = "w800dp-h480dp-land")
    fun compactEnglishSettingsOwnershipPagesRemainReadable() {
        AirPlayPersistence.saveAppLanguage(
            RuntimeEnvironment.getApplication(),
            AppLanguage.ENGLISH,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())

        listOf(
            R.string.settings_category_advanced to "settings-compact-driving-en",
            R.string.settings_category_display to "settings-compact-display-en",
            R.string.settings_category_audio to "settings-compact-audio-en",
            R.string.settings_category_diagnostics to "settings-compact-system-en",
        ).forEach { (category, screenshotName) ->
            openCategory(activity, category)
            layoutRoot(activity, width = 800, height = 480).also { root ->
                assertSettingsNavigationGeometry(activity, root, expectedScreenWidthDp = 800)
                assertNoTruncatedText(root)
                saveScreenshot(root, screenshotName, width = 800, height = 480)
            }
        }

        openCategory(activity, R.string.settings_category_display)
        openSubpage(activity, R.string.display_calibration)
        layoutRoot(activity, width = 800, height = 480).also { root ->
            assertNoTruncatedText(root)
            saveScreenshot(
                root,
                "settings-compact-display-calibration-en",
                width = 800,
                height = 480,
            )
        }

        openCategory(activity, R.string.settings_category_audio)
        openSubpage(activity, R.string.audio_advanced)
        layoutRoot(activity, width = 800, height = 480).also { root ->
            assertNoTruncatedText(root)
            saveScreenshot(
                root,
                "settings-compact-advanced-audio-en",
                width = 800,
                height = 480,
            )
        }
        activity.finish()
    }

    @Test
    fun settingsNavigationWidthUsesStableResponsiveBounds() {
        assertEquals(176, settingsNavigationWidthDp(800))
        assertEquals(192, settingsNavigationWidthDp(1_200))
        assertEquals(288, settingsNavigationWidthDp(1_920))
    }

    @Test
    fun startupBehaviorLivesInSystemAndKeepsExistingPreferences() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveAutoStartOnBoot(application, false)
        GeekPlayPreferences.saveAutoConnect(application, false)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()

        assertNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.open_after_car_starts),
            ),
        )
        assertNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.connect_when_open),
            ),
        )

        openCategory(activity, R.string.settings_category_diagnostics)
        requireNotNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.open_after_car_starts),
            ),
        ).performClick()
        requireNotNull(
            findSwitch(
                layoutRoot(activity),
                activity.getString(R.string.connect_when_open),
            ),
        ).performClick()

        assertTrue(AirPlayPersistence.loadAutoStartOnBoot(application))
        assertTrue(GeekPlayPreferences.autoConnect(application))
        activity.finish()
        AirPlayPersistence.saveAutoStartOnBoot(application, false)
        GeekPlayPreferences.saveAutoConnect(application, false)
    }

    @Test
    fun systemBarsChoicePreservesAllFourExistingPreferenceCombinations() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveHideTopBar(application, true)
        AirPlayPersistence.saveHideBottomBar(application, true)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        openCategory(activity, R.string.settings_category_display)

        data class Mode(
            val label: Int,
            val hideTopBar: Boolean,
            val hideBottomBar: Boolean,
        )

        val modes = listOf(
            Mode(R.string.system_bars_hide_both, true, true),
            Mode(R.string.system_bars_show_top, false, true),
            Mode(R.string.system_bars_show_bottom, true, false),
            Mode(R.string.system_bars_show_both, false, false),
        )
        modes.forEachIndexed { index, mode ->
            val summary = activity.getString(
                R.string.choice_summary,
                activity.getString(R.string.system_bars),
                activity.getString(modes.getOrElse(index - 1) { modes.first() }.label),
            )
            requireNotNull(findText(layoutRoot(activity), summary)).performClick()
            val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
            val option = dialog.listView.adapter.getView(index, null, dialog.listView)
            requireNotNull(dialog.listView.onItemClickListener).onItemClick(
                dialog.listView,
                option,
                index,
                dialog.listView.adapter.getItemId(index),
            )
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()

            assertEquals(
                activity.getString(mode.label),
                mode.hideTopBar,
                AirPlayPersistence.loadHideTopBar(application),
            )
            assertEquals(
                activity.getString(mode.label),
                mode.hideBottomBar,
                AirPlayPersistence.loadHideBottomBar(application),
            )
        }
        saveScreenshot(layoutRoot(activity), "display-system-bars")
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
            findViewWithContentDescription(
                layoutRoot(activity),
                activity.getString(R.string.wireless_settings),
            ),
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
        )
        assertFalse(visibleText.contains(activity.getString(R.string.hotspot_ssid)))
        assertFalse(visibleText.contains(activity.getString(R.string.hotspot_password)))
        assertFalse(
            visibleText.any { it.contains("channel", ignoreCase = true) || it.contains("信道") },
        )
        assertTrue(visibleText.contains(rememberedDevice.name))
        activity.finish()
    }

    @Test
    fun carLifeWirelessSettingsManageSuccessfulAndroidDevices() {
        ShadowBuild.setProduct("GKUI")
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessProjectionMode(
            application,
            WirelessProjectionMode.CARLIFE,
        )
        AirPlayPersistence.saveWirelessCarLifeNetworkMode(
            application,
            WirelessHotspotMode.WIFI_P2P,
        )
        val rememberedDevice = WirelessCarLifeDevice(
            "AA:BB:CC:DD:EE:02",
            "Family Android",
        )
        AirPlayPersistence.rememberWirelessCarLifeDevice(application, rememberedDevice)
        AirPlayPersistence.saveWirelessCarLifeBluetoothAddress(
            application,
            rememberedDevice.address,
        )
        AirPlayPersistence.saveWirelessCarLifeBluetoothName(
            application,
            rememberedDevice.name,
        )
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(
            activity,
            listOf(
                WirelessBluetoothDevice(
                    rememberedDevice.address,
                    rememberedDevice.name,
                ),
            ),
        )
        requireNotNull(
            findViewWithContentDescription(
                layoutRoot(activity),
                activity.getString(R.string.wireless_settings),
            ),
        ).performClick()
        val root = layoutRoot(activity)
        val visibleText = visibleText(root)

        assertContains(
            activity,
            visibleText,
            R.string.wireless_settings,
            R.string.remembered_android_phones,
            R.string.remembered_android_phones_description,
            R.string.forget_device,
        )
        assertFalse(visibleText.contains(activity.getString(R.string.remembered_iphones_description)))
        assertTrue(visibleText.contains(rememberedDevice.name))
        saveScreenshot(root, "wireless-carlife-remembered-devices")

        requireNotNull(findText(root, activity.getString(R.string.forget_device))).performClick()
        assertTrue(AirPlayPersistence.loadWirelessCarLifeDevices(activity).isEmpty())
        assertEquals("", AirPlayPersistence.loadWirelessCarLifeBluetoothAddress(activity))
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

    private fun layoutRoot(
        activity: GeekPlayActivity,
        width: Int = 1920,
        height: Int = 720,
    ): View {
        val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        layoutAtTestViewport(root, width, height)
        return root
    }

    private fun layoutAtTestViewport(
        root: View,
        width: Int = 1920,
        height: Int = 720,
    ) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
    }

    private fun assertFullyVisible(view: View) {
        val visible = Rect()
        assertTrue("View is not visible: $view", view.getGlobalVisibleRect(visible))
        assertEquals("View is vertically clipped: $view", view.height, visible.height())
        assertEquals("View is horizontally clipped: $view", view.width, visible.width())
    }

    private fun assertNoTruncatedText(root: View) {
        allViews(root).filterIsInstance<TextView>().forEach { view ->
            view.layout?.let { textLayout ->
                for (line in 0 until textLayout.lineCount) {
                    assertEquals("Truncated: ${view.text}", 0, textLayout.getEllipsisCount(line))
                }
            }
        }
    }

    private fun assertSettingsNavigationGeometry(
        activity: GeekPlayActivity,
        root: View,
        expectedScreenWidthDp: Int,
    ) {
        val body = (root as ViewGroup).getChildAt(0) as ViewGroup
        val navigation = body.getChildAt(0) as ViewGroup
        assertEquals(
            (settingsNavigationWidthDp(expectedScreenWidthDp) *
                activity.resources.displayMetrics.density).toInt(),
            navigation.width,
        )
        val categories = navigation.getChildAt(0) as ViewGroup
        assertEquals(5, categories.childCount)
        repeat(categories.childCount) { index ->
            val item = categories.getChildAt(index) as TextView
            assertEquals(
                (56 * activity.resources.displayMetrics.density).toInt(),
                item.height,
            )
            assertEquals(
                17f * activity.resources.displayMetrics.density *
                    activity.resources.configuration.fontScale,
                item.textSize,
                0.01f,
            )
            val marker = requireNotNull(item.compoundDrawables[0])
            assertEquals(
                (4 * activity.resources.displayMetrics.density).toInt(),
                marker.bounds.width(),
            )
            assertEquals(
                (28 * activity.resources.displayMetrics.density).toInt(),
                marker.bounds.height(),
            )
        }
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

    private fun openSubpage(activity: GeekPlayActivity, entry: Int): List<String> {
        val root = layoutRoot(activity)
        requireNotNull(findText(root, activity.getString(entry))).performClick()
        return visibleText(layoutRoot(activity))
    }

    @Test
    fun carPlayThemeModeOffersAutomaticDaytimeAndNighttimeChoices() {
        val application = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveCarPlayThemeMode(application, CarPlayThemeMode.AUTO)
        val activity = Robolectric.buildActivity(GeekPlayActivity::class.java).setup().get()
        setWirelessCandidates(activity, emptyList())
        openCategory(activity, R.string.settings_category_display)

        val title = activity.getString(R.string.carplay_theme_mode)
        val summary = activity.getString(
            R.string.choice_summary,
            title,
            activity.getString(R.string.carplay_theme_auto),
        )
        saveScreenshot(layoutRoot(activity), "display-carplay-theme-mode")
        requireNotNull(findText(layoutRoot(activity), summary)).performClick()
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        val options = (0 until dialog.listView.adapter.count).map { index ->
            dialog.listView.adapter.getItem(index).toString()
        }
        assertEquals(
            listOf(
                activity.getString(R.string.carplay_theme_auto),
                activity.getString(R.string.carplay_theme_light),
                activity.getString(R.string.carplay_theme_dark),
            ),
            options,
        )
        dialog.dismiss()
        activity.finish()
        AirPlayPersistence.saveCarPlayThemeMode(application, CarPlayThemeMode.AUTO)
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

    private fun allViews(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) {
            repeat(view.childCount) { index -> addAll(allViews(view.getChildAt(index))) }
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

    private fun findViewWithContentDescription(view: View, description: String): View? {
        if (view.contentDescription == description) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findViewWithContentDescription(view.getChildAt(index), description)?.let {
                    return it
                }
            }
        }
        return null
    }

    private fun clickSettingRow(root: View, title: String) {
        var target: View? = requireNotNull(findText(root, title))
        while (target != null && !target.isClickable) {
            target = target.parent as? View
        }
        requireNotNull(target).performClick()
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

    private fun findEditText(view: View, description: String): EditText? {
        if (view is EditText && view.contentDescription == description) return view
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findEditText(view.getChildAt(index), description)?.let { return it }
            }
        }
        return null
    }

    private fun globalBounds(view: View): Rect =
        Rect().also { assertTrue(view.getGlobalVisibleRect(it)) }

    private fun saveScreenshot(
        root: View,
        name: String,
        width: Int = 1920,
        height: Int = 720,
    ) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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
