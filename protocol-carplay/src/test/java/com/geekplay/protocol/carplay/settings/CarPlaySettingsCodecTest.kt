package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlaySettingsCodecTest {
    @Test
    fun currentFormatRoundTripsOneTypedValue() {
        val value = CarPlaySettings(
            displayScaleTenths = 7,
            hevcEnabled = false,
            hevcSoftwareDecoderEnabled = true,
            advancedAudioChannelMapping = true,
            carBluetoothAudioEnabled = true,
            audioPacketCaptureEnabled = true,
            oemLabel = "Vehicle",
            dock = CarPlayDock.DRIVER_SIDE,
            rightHandDrive = true,
        )

        val decoded = CarPlaySettingsCodec.decode(CarPlaySettingsCodec.encode(value))

        assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
        assertEquals(value.normalized(), decoded.value)
    }

    @Test
    fun missingFieldsUseDefaultsWithoutDiscardingConfiguredValues() {
        val defaults = CarPlaySettings(oemLabel = "Profile Vehicle")

        listOf(
            emptyMap<String, Any>(),
            mapOf(
                "oem_label" to "Stale value",
            ),
        ).forEach { values ->
            val decoded = CarPlaySettingsCodec.decode(values, defaults)
            assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
            assertEquals(values["oem_label"] ?: defaults.oemLabel, decoded.value.oemLabel)
            assertEquals(false, decoded.value.carBluetoothAudioEnabled)
        }
    }

    @Test
    fun bluetoothModeAcceptsOnlyBooleanAndPreservesOtherCompatibleFields() {
        val decoded = CarPlaySettingsCodec.decode(mapOf(
            "car_bluetooth_audio_enabled" to "true",
            "oem_label" to "Configured label",
        ))
        assertEquals(false, decoded.value.carBluetoothAudioEnabled)
        assertEquals("Configured label", decoded.value.oemLabel)
        assertEquals(true, CarPlaySettingsCodec.decode(
            mapOf("car_bluetooth_audio_enabled" to true),
        ).value.carBluetoothAudioEnabled)
    }

    @Test
    fun malformedCurrentValuesUseTypedDefaultsAndNormalizeBounds() {
        val defaults = CarPlaySettings(
            oemLabel = "Default Label",
            dock = CarPlayDock.BOTTOM,
        )
        val decoded = CarPlaySettingsCodec.decode(
            mapOf(
                "display_scale_tenths" to 99,
                "oem_label" to 7,
                "dock" to "MISSING",
            ),
            defaults,
        )

        assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
        assertEquals(CarPlaySettings.MAX_DISPLAY_SCALE_TENTHS, decoded.value.displayScaleTenths)
        assertEquals(defaults.oemLabel, decoded.value.oemLabel)
        assertEquals(defaults.dock, decoded.value.dock)
    }
}
