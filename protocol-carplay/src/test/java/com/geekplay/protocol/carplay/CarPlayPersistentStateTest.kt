package com.geekplay.protocol.carplay

import android.content.Context
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarPlayPersistentStateTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        preferences().edit().clear().commit()
    }

    @Test
    fun wirelessOnboardingRequiresACompleteStoredControllerKey() {
        val state = CarPlayPersistentState(context)
        assertFalse(state.hasPairings())

        preferences().edit()
            .putStringSet("pairing_ids", setOf("phone"))
            .commit()
        assertFalse(state.hasPairings())

        preferences().edit()
            .putString("pairing.phone", "not-hex")
            .commit()
        assertFalse(state.hasPairings())

        preferences().edit()
            .putString("pairing.phone", "0102")
            .commit()
        assertTrue(state.hasPairings())
        assertTrue(CarPlaySessionFactory.hasKnownWirelessController(context))
    }

    @Test
    fun learnedIpv4PreferenceSurvivesRestartButNotADifferentNetworkConfiguration() {
        val request = HeadUnitNetworkRequest(
            HeadUnitNetworkMode.MANUAL_HOTSPOT,
            HeadUnitWifiCredentials("test-hotspot", "test-password", HeadUnitWifiSecurity.WPA2),
        )
        val wifiDirect = HeadUnitNetworkRequest(HeadUnitNetworkMode.WIFI_DIRECT)
        val state = CarPlayPersistentState(context)
        assertFalse(state.prefersWirelessIpv4(request))
        state.rememberWirelessIpv4(request)

        val reopened = CarPlayPersistentState(context)
        assertTrue(reopened.prefersWirelessIpv4(request))
        assertFalse(reopened.prefersWirelessIpv4(wifiDirect))
        assertFalse(reopened.prefersWirelessIpv4(request.copy(channel = 6)))
        val credentials = requireNotNull(request.credentials)
        assertFalse(reopened.prefersWirelessIpv4(request.copy(credentials = credentials.copy(ssid = "different-hotspot"))))
        assertFalse(reopened.prefersWirelessIpv4(request.copy(credentials = credentials.copy(passphrase = "other-password"))))
    }

    private fun preferences() =
        context.getSharedPreferences("geekplay_v1_carplay_pairing", Context.MODE_PRIVATE)
}
