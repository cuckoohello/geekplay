package com.geekplay

import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.ui.host.HostVideoScaleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeStatusPresenterTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext
    private val presenter = CarLifeStatusPresenter(context)

    @Test
    fun wirelessNetworkReadyKeepsCredentialsAndEndpointFactsTogether() {
        val presentation = requireNotNull(
            presenter.present(
                CarLifeStatus.WirelessNetworkReady(
                    ssid = "CarLife",
                    passphrase = "password",
                    band = "5 GHz",
                    channel = 149,
                ),
            ),
        )

        assertTrue(presentation.stage!!.contains("ready", ignoreCase = true))
        assertTrue(presentation.wirelessNetworkSummary!!.contains("CarLife"))
        assertTrue(presentation.wirelessNetworkSummary.contains("password"))
        assertTrue(presentation.wirelessNetworkSummary.contains("149"))
    }

    @Test
    fun videoConfigurationProducesFitGeometry() {
        val geometry = requireNotNull(
            presenter.present(CarLifeStatus.VideoConfigured(1_280, 720))?.videoGeometry,
        )

        assertEquals(1_280, geometry.canvasWidth)
        assertEquals(720, geometry.canvasHeight)
        assertEquals(HostVideoScaleMode.FIT, geometry.scaleMode)
    }

    @Test
    fun failuresRemainOwnedByCoordinatorFailurePolicy() {
        assertNull(
            presenter.present(
                CarLifeStatus.Failed(
                    CarLifeFailure(CarLifeFailureKind.INTERNAL, "failed"),
                ),
            ),
        )
    }
}
