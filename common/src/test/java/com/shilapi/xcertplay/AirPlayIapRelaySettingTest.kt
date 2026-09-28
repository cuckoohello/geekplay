package com.shilapi.xcertplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 29], manifest = Config.NONE)
class AirPlayIapRelaySettingTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun clearPreferences() {
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("airplay_iap_relay_enabled")
            .remove("app_language")
            .commit()
    }

    @Test
    fun relayDefaultsToDisabledAndRoundTrips() {
        assertFalse(AirPlayPersistence.loadAirPlayIapRelayEnabled(context))

        AirPlayPersistence.saveAirPlayIapRelayEnabled(context, true)
        assertTrue(AirPlayPersistence.loadAirPlayIapRelayEnabled(context))

        AirPlayPersistence.saveAirPlayIapRelayEnabled(context, false)
        assertFalse(AirPlayPersistence.loadAirPlayIapRelayEnabled(context))
    }

    @Test
    fun settingsDescribeTransportOnlyScopeInBothLanguages() {
        assertSettingsContains(
            AppLanguage.SIMPLIFIED_CHINESE,
            "无线准备",
            "AirPlay iAP Relay（实验）",
            "下次连接时接受 AirPlay type-130 iAP2 传输。本开关不会启动蓝牙或配置 Wi-Fi。",
        )
        assertSettingsContains(
            AppLanguage.ENGLISH,
            "Wireless preparation",
            "AirPlay iAP relay (experimental)",
            "Accept the AirPlay type-130 iAP2 transport on the next connection. " +
                "This does not start Bluetooth or configure Wi-Fi.",
        )
    }

    @Test
    fun settingsSwitchPersistsRelaySelection() {
        AirPlayPersistence.saveAppLanguage(context, AppLanguage.ENGLISH)
        val controller = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup()
        val root = controller.get().findViewById<View>(android.R.id.content)
        val relaySwitch = requireNotNull(findRelaySwitch(root))

        assertFalse(relaySwitch.isChecked)
        relaySwitch.isChecked = true
        assertTrue(AirPlayPersistence.loadAirPlayIapRelayEnabled(context))

        controller.pause().stop().destroy()
    }

    private fun assertSettingsContains(language: AppLanguage, vararg expected: String) {
        AirPlayPersistence.saveAppLanguage(context, language)
        val controller = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup()
        val texts = collectText(controller.get().findViewById(android.R.id.content))

        expected.forEach { value -> assertTrue("$value was not rendered", value in texts) }
        controller.pause().stop().destroy()
    }

    private fun collectText(view: View): List<String> = buildList {
        if (view is TextView) add(view.text.toString())
        if (view is ViewGroup) {
            repeat(view.childCount) {
                addAll(collectText(view.getChildAt(it)))
            }
        }
    }

    private fun findRelaySwitch(view: View): Switch? {
        if (view is Switch && view.contentDescription == "AirPlay iAP relay (experimental)") {
            return view
        }
        if (view is ViewGroup) {
            repeat(view.childCount) { index ->
                findRelaySwitch(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
