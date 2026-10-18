package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CarLifeConnectionPresenterTest {
    @Test
    fun stageAndWirelessSummaryRemainOneOwnedSnapshot() {
        val presenter = CarLifeConnectionPresenter()

        presenter.updateWirelessNetworkSummary("SSID · 5 GHz")
        presenter.updateStage(
            "Waiting",
            requiresAttention = true,
            retryAvailable = true,
        )

        assertEquals("SSID · 5 GHz", presenter.state.wirelessNetworkSummary)
        assertEquals("Waiting", presenter.state.stage)
        assertEquals(true, presenter.state.requiresAttention)
        assertEquals(true, presenter.state.retryAvailable)

        presenter.clearWirelessNetworkSummary()

        assertEquals("", presenter.state.wirelessNetworkSummary)
        assertFalse(presenter.state.problem != null)
    }
}
