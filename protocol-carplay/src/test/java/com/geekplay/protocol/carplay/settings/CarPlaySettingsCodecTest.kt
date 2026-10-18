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
            locationReportingEnabled = true,
        )

        val decoded = CarPlaySettingsCodec.decode(CarPlaySettingsCodec.encode(value))

        assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
        assertEquals(value.normalized(), decoded.value)
    }

    @Test
    fun missingOrDifferentSchemaResetsTheWholeValue() {
        val defaults = CarPlaySettings(oemLabel = "Profile Vehicle")

        listOf(
            emptyMap<String, Any>(),
            mapOf(
                CarPlaySettingsCodec.KEY_SCHEMA_VERSION to 999,
                "oem_label" to "Stale value",
            ),
        ).forEach { values ->
            val decoded = CarPlaySettingsCodec.decode(values, defaults)
            assertTrue(decoded is ProtocolSettingsDecodeResult.Reset)
            assertEquals(defaults.normalized(), decoded.value)
        }
    }

    @Test
    fun malformedCurrentValuesUseTypedDefaultsAndNormalizeBounds() {
        val defaults = CarPlaySettings(
            model = "Default Model",
            dock = CarPlayDock.BOTTOM,
        )
        val decoded = CarPlaySettingsCodec.decode(
            mapOf(
                CarPlaySettingsCodec.KEY_SCHEMA_VERSION to
                    CarPlaySettingsCodec.CURRENT_SCHEMA_VERSION,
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
            CarPlaySettings.MIN_MICROPHONE_GAIN_PERCENT,
            decoded.value.microphoneGainPercent,
        )
        assertEquals(defaults.model, decoded.value.model)
        assertEquals(defaults.dock, decoded.value.dock)
    }
}
