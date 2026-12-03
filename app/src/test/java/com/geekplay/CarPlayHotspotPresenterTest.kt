package com.geekplay

import android.content.res.Configuration
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.orchestration.CarPlayStatus
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayHotspotPresenterTest {
    private val presenter = CarPlayHotspotPresenter(RuntimeEnvironment.getApplication())

    @Test
    fun idleNetworkDoesNotClaimThatTheSystemHotspotIsOffOrStopped() {
        for (mode in WirelessHotspotMode.entries) {
            assertTrue(presenter.summary(wirelessEnabled = true, mode).contains("Not used for projection"))
            presenter.reset()
            assertTrue(presenter.summary(wirelessEnabled = true, mode).contains("Not used for projection"))
        }
    }

    @Test
    fun namesTheSelectedModeWithoutInferringTheSystemHotspotState() {
        val direct = presenter.summary(true, WirelessHotspotMode.WIFI_P2P)
        val hotspot = presenter.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
        assertTrue(direct.startsWith("Wi-Fi Direct:"))
        assertTrue(hotspot.startsWith("Head-unit hotspot:"))
        assertTrue(hotspot.contains("Not used for projection"))
    }

    @Test
    fun chineseSummarySeparatesTheSelectedModeFromProjectionUse() {
        val app = RuntimeEnvironment.getApplication()
        val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            setLocale(Locale.SIMPLIFIED_CHINESE)
        })
        val localized = CarPlayHotspotPresenter(context)
        assertEquals("原车热点：未用于投屏", localized.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT))
        assertEquals("Wi-Fi Direct：未用于投屏", localized.summary(true, WirelessHotspotMode.WIFI_P2P))
    }

    @Test
    fun repeatedSummaryReadsKeepActiveNetworkFactsAndDisconnectClearsThem() {
        presenter.accept(CarPlayStatus.HotspotReady("GeekPlay", "5 GHz", 149,
            "02:00:00:00:00:01", "192.168.43.1", "OEM hotspot"), true)
        presenter.accept(CarPlayStatus.WirelessActive, true)
        val summary = presenter.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT)
        assertTrue(summary.startsWith("Head-unit hotspot: Active"))
        assertTrue(summary.contains("SSID: GeekPlay"))
        assertTrue(summary.contains("Backend: OEM hotspot"))
        assertEquals(summary, presenter.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT))
        presenter.reset()
        assertEquals("Head-unit hotspot: Not used for projection",
            presenter.summary(true, WirelessHotspotMode.HEAD_UNIT_HOTSPOT))
        assertEquals("Wi-Fi Direct: Not used for projection",
            presenter.summary(true, WirelessHotspotMode.WIFI_P2P))
    }

    @Test
    fun rendersProtocolNetworkFactsAfterAReadyTransition() {
        assertTrue(
            presenter.accept(
                CarPlayStatus.HotspotReady(
                    ssid = "GeekPlay",
                    band = "5 GHz",
                    channel = 149,
                    bssid = "02:00:00:00:00:01",
                    address = "192.168.43.1",
                    backend = "Wi-Fi Direct",
                ),
                wirelessEnabled = true,
            ),
        )

        val summary = presenter.summary(wirelessEnabled = true, WirelessHotspotMode.WIFI_P2P)
        assertTrue(summary.contains("GeekPlay"))
        assertTrue(summary.contains("5 GHz"))
        assertTrue(summary.contains("149"))
        assertTrue(summary.contains("Wi-Fi Direct"))
    }

    @Test
    fun ignoresWirelessUpdatesWhenTheSelectedMethodIsWired() {
        assertFalse(
            presenter.accept(
                CarPlayStatus.StartingHotspot,
                wirelessEnabled = false,
            ),
        )
        assertTrue(
            presenter.summary(wirelessEnabled = false, WirelessHotspotMode.HEAD_UNIT_HOTSPOT).contains(
                RuntimeEnvironment.getApplication().getString(
                    R.string.carplay_settings_network_wired,
                ),
            ),
        )
    }
}
