package com.geekplay

import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.orchestration.CarPlayFailureStage
import com.geekplay.orchestration.CarPlayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayStatusPresenterTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private var wireless = false
    private val presenter = CarPlayStatusPresenter(context) { wireless }

    @Test
    fun attachingNetworkUsesTheActiveCarPlayTransportCopy() {
        val wired = presenter.present(CarPlayStatus.AttachingNetwork)
        wireless = true
        val wirelessCopy = presenter.present(CarPlayStatus.AttachingNetwork)

        assertEquals(context.getString(R.string.carplay_status_attaching_network), wired)
        assertEquals(context.getString(R.string.carplay_status_starting_airplay), wirelessCopy)
    }

    @Test
    fun hotspotPresentationIncludesBackendEndpointAndAutoChannel() {
        val copy = presenter.present(
            CarPlayStatus.HotspotReady(
                backend = "Android",
                ssid = "CarPlay",
                band = "5 GHz",
                channel = 0,
                bssid = "02:00:00:00:00:00",
                address = "192.0.2.1",
            ),
        )

        assertTrue(copy.contains("Android"))
        assertTrue(copy.contains("CarPlay"))
        assertTrue(copy.contains("5 GHz"))
        assertTrue(copy.contains(context.getString(R.string.carplay_status_channel_auto)))
    }

    @Test
    fun typedFailureKeepsTheExistingUserFacingCategory() {
        val failure = CarPlayFailure(
            stage = CarPlayFailureStage.MFI_AUTHENTICATION,
            kind = CarPlayFailureKind.PROTOCOL,
            detail = "failed",
        )

        assertEquals(
            context.getString(R.string.carplay_failure_authentication),
            presenter.present(failure),
        )
    }
}
