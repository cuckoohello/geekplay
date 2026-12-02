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
            microphoneGainPercent = 170,
            manufacturer = " Maker ",
            model = "Model",
            oemLabel = "Vehicle",
            widthPhysicalMm = 250,
            physicalSizeBasis = PhysicalSizeBasis.HEIGHT,
            dock = CarPlayDock.DRIVER_SIDE,
            rightHandDrive = true,
            safeAreaDrawOutside = false,
            safeAreas = mapOf(
                com.geekplay.vehicle.DisplaySize(1920, 720) to com.geekplay.vehicle.DisplayArea(10, 20, 1900, 700),
            ),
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
            "microphone_gain_percent" to 150,
        ))
        assertEquals(false, decoded.value.carBluetoothAudioEnabled)
        assertEquals(150, decoded.value.microphoneGainPercent)
        assertEquals(true, CarPlaySettingsCodec.decode(
            mapOf("car_bluetooth_audio_enabled" to true),
        ).value.carBluetoothAudioEnabled)
    }

    @Test
    fun malformedCurrentValuesUseTypedDefaultsAndNormalizeBounds() {
        val defaults = CarPlaySettings(
            model = "Default Model",
            dock = CarPlayDock.BOTTOM,
        )
        val decoded = CarPlaySettingsCodec.decode(
            mapOf(
                "display_scale_tenths" to 99,
                "microphone_gain_percent" to -1,
                "model" to 7,
                "dock" to "MISSING",
            ),
            defaults,
        )

        assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
        assertEquals(CarPlaySettings.MAX_DISPLAY_SCALE_TENTHS, decoded.value.displayScaleTenths)
        assertEquals(
            defaults.microphoneGainPercent,
            decoded.value.microphoneGainPercent,
        )
        assertEquals(defaults.model, decoded.value.model)
        assertEquals(defaults.dock, decoded.value.dock)
    }
}
