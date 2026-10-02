package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayRuntimeConfigTest {
    @Test
    fun wirelessHotspotModeHasOnlyTheTwoUserFacingChoices() {
        assertEquals(
            listOf(
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                WirelessHotspotMode.WIFI_P2P,
            ),
            WirelessHotspotMode.entries,
        )
    }

    @Test
    fun wiredTransportDoesNotRequireManualHotspotCredentials() {
        val config = CarPlayRuntimeConfig(
            identification = identification(),
            transport = CarPlayTransport.WIRED,
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )

        assertEquals(CarPlayTransport.WIRED, config.transport)
    }

    @Test
    fun wirelessManualTransportRequiresSsid() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            CarPlayRuntimeConfig(
                identification = identification(),
                transport = CarPlayTransport.WIRELESS,
                wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            )
        }

        assertEquals(
            "manualHotspotSsid is required in head-unit hotspot mode",
            error.message,
        )
    }

    @Test
    fun wirelessSppValidationDoesNotRequireHotspotCredentials() {
        val config = CarPlayRuntimeConfig(
            identification = identification(),
            transport = CarPlayTransport.WIRELESS,
            wirelessSppValidationOnly = true,
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )

        assertTrue(config.wirelessSppValidationOnly)
    }

    @Test
    fun wifiDirectDoesNotRequireManualCredentials() {
        val config = CarPlayRuntimeConfig(
            identification = identification(),
            transport = CarPlayTransport.WIRELESS,
            wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
        )

        assertEquals(WirelessHotspotMode.WIFI_P2P, config.wirelessHotspotMode)
    }

    private fun identification() = Iap2IdentificationConfig(
        name = "test",
        modelIdentifier = "test",
        manufacturer = "test",
        serialNumber = "test",
        firmwareVersion = "1.0",
        hardwareVersion = "1.0",
    )
}
