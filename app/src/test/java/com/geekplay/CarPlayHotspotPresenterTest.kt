package com.geekplay

import com.geekplay.orchestration.CarPlayStatus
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

        val summary = presenter.summary(wirelessEnabled = true)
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
            presenter.summary(wirelessEnabled = false).contains(
                RuntimeEnvironment.getApplication().getString(
                    R.string.carplay_settings_hotspot_state_off,
                ),
            ),
        )
    }
}
