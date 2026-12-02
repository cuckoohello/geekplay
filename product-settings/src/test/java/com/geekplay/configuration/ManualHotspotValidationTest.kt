package com.geekplay.configuration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualHotspotValidationTest {
    @Test
    fun validatesEveryManualHotspotConstraintAtTheSettingsOwner() {
        val valid = ProjectionNetworkSettings(
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            manualHotspotSsid = "Head Unit",
            manualHotspotPassphrase = "password",
            manualHotspotBand = ManualHotspotBand.GHZ_5,
            manualHotspotChannel = 149,
            manualHotspotSecurity = ManualHotspotSecurity.WPA2,
        )
        assertNull(valid.manualHotspotValidationError())

        val samples = listOf(
            valid.copy(manualHotspotSsid = "") to
                ManualHotspotValidationError.SSID_REQUIRED,
            valid.copy(manualHotspotSsid = "x".repeat(33)) to
                ManualHotspotValidationError.SSID_TOO_LONG,
            valid.copy(manualHotspotSsid = "Head\u0000Unit") to
                ManualHotspotValidationError.SSID_CONTAINS_NUL,
            valid.copy(manualHotspotChannel = 197) to
                ManualHotspotValidationError.CHANNEL_OUT_OF_RANGE,
            valid.copy(
                manualHotspotBand = ManualHotspotBand.GHZ_2_4,
                manualHotspotChannel = 149,
            ) to ManualHotspotValidationError.CHANNEL_INCOMPATIBLE_WITH_BAND,
            valid.copy(manualHotspotPassphrase = "pass\u0000word") to
                ManualHotspotValidationError.PASSPHRASE_CONTAINS_NUL,
            valid.copy(
                manualHotspotSecurity = ManualHotspotSecurity.OPEN,
                manualHotspotPassphrase = "password",
            ) to ManualHotspotValidationError.OPEN_NETWORK_HAS_PASSPHRASE,
            valid.copy(manualHotspotPassphrase = "short") to
                ManualHotspotValidationError.SECURE_PASSPHRASE_LENGTH,
        )

        samples.forEach { (settings, expected) ->
            assertEquals(expected, settings.manualHotspotValidationError())
        }
    }

    @Test
    fun automaticChannelZeroIsValidForEveryBand() {
        enumValues<ManualHotspotBand>().forEach { band ->
            assertNull(
                ProjectionNetworkSettings(
                    wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                    manualHotspotSsid = "Head Unit",
                    manualHotspotPassphrase = "",
                    manualHotspotBand = band,
                    manualHotspotChannel = 0,
                    manualHotspotSecurity = ManualHotspotSecurity.OPEN,
                ).manualHotspotValidationError(),
            )
        }
    }
}
