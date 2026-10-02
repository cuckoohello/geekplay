package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayRuntimeConfigTest {
    @Test
    fun wiredTransportDoesNotRequireManualHotspotCredentials() {
        val config = CarPlayRuntimeConfig(
            identification = identification(),
            transport = CarPlayTransport.WIRED,
            wirelessHotspotMode = WirelessHotspotMode.MANUAL,
        )

        assertEquals(CarPlayTransport.WIRED, config.transport)
    }

    @Test
    fun wirelessManualTransportRequiresSsid() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            CarPlayRuntimeConfig(
                identification = identification(),
                transport = CarPlayTransport.WIRELESS,
                wirelessHotspotMode = WirelessHotspotMode.MANUAL,
            )
        }

        assertEquals(
            "manualHotspotSsid is required in manual hotspot mode",
            error.message,
        )
    }

    @Test
    fun wirelessSppValidationDoesNotRequireHotspotCredentials() {
        val config = CarPlayRuntimeConfig(
            identification = identification(),
            transport = CarPlayTransport.WIRELESS,
            wirelessSppValidationOnly = true,
            wirelessHotspotMode = WirelessHotspotMode.MANUAL,
        )

        assertTrue(config.wirelessSppValidationOnly)
    }

    @Test
    fun managedHotspotModesDoNotRequireManualCredentials() {
        listOf(
            WirelessHotspotMode.GKUI_LEGACY_SOFT_AP,
            WirelessHotspotMode.WIFI_P2P,
        ).forEach { mode ->
            val config = CarPlayRuntimeConfig(
                identification = identification(),
                transport = CarPlayTransport.WIRELESS,
                wirelessHotspotMode = mode,
            )

            assertEquals(mode, config.wirelessHotspotMode)
        }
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
