package com.shilapi.xcertplay

import com.shilapi.xcertplay.orchestration.CarPlayStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GocFirmwareFailureRoutingTest {
    @Test
    fun onlyRuntimeSppUuidFailureOffersFirmwareManagement() {
        assertTrue(
            shouldOfferE01GocFirmwareManagement(
                CarPlayStatus.Failed("wireless spp-connect: UUID128 channel unavailable"),
            ),
        )
        assertFalse(
            shouldOfferE01GocFirmwareManagement(
                CarPlayStatus.Failed("wireless hotspot-start: hotspot did not start"),
            ),
        )
        assertFalse(
            shouldOfferE01GocFirmwareManagement(CarPlayStatus.WaitingForWirelessSpp),
        )
    }
}
