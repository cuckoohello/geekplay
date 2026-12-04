package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlaySettingsCodecTest {
    @Test
    fun microphoneProfileDefaultIsUsedOnlyWhenUserHasNotChosenAnEncoding() {
        for (pcmOnly in listOf(null, true, false)) {
            val profile = com.geekplay.vehicle.HeadUnitProfiles.STANDARD_ANDROID.copy(
                microphone = com.geekplay.vehicle.HeadUnitMicrophoneProfile(pcmOnly),
            )
            val defaults = CarPlaySettingsRegistration.freshInstallDefaults(
                profile, com.geekplay.configuration.ProductIdentity("Test", "test"),
            )
            assertEquals(if (pcmOnly == true) WirelessMicrophoneEncoding.PCM_ONLY else WirelessMicrophoneEncoding.AUTOMATIC,
                CarPlaySettingsCodec.decode(emptyMap<String, Any>(), defaults).value.wirelessMicrophoneEncoding)
            for (choice in WirelessMicrophoneEncoding.entries) {
                val stored = CarPlaySettingsCodec.encode(defaults.copy(wirelessMicrophoneEncoding = choice))
                assertEquals(choice, CarPlaySettingsCodec.decode(stored, defaults).value.wirelessMicrophoneEncoding)
            }
        }
    }

    @Test
    fun wirelessMicrophoneEncodingDefaultsToAutomaticAndRoundTripsBothChoices() {
        assertEquals(WirelessMicrophoneEncoding.AUTOMATIC,
            CarPlaySettingsCodec.decode(emptyMap<String, Any>()).value.wirelessMicrophoneEncoding)
        for (encoding in WirelessMicrophoneEncoding.entries) {
            val value = CarPlaySettings(wirelessMicrophoneEncoding = encoding)
            val encoded = CarPlaySettingsCodec.encode(value)
            assertEquals(encoding.name, encoded["wireless_microphone_encoding"])
            assertEquals(value, CarPlaySettingsCodec.decode(encoded).value)
        }
    }

    @Test
    fun currentFormatRoundTripsOneTypedValue() {
        val value = CarPlaySettings(
            displayScaleTenths = 7,
            hevcEnabled = false,
            hevcSoftwareDecoderEnabled = true,
            advancedAudioChannelMapping = true,
            carBluetoothAudioEnabled = true,
            audioPacketCaptureEnabled = true,
            wirelessMicrophoneEncoding = WirelessMicrophoneEncoding.PCM_ONLY,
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
            model = "Default Model",
            dock = CarPlayDock.BOTTOM,
        )
        val decoded = CarPlaySettingsCodec.decode(
            mapOf(
                "display_scale_tenths" to 99,
                "model" to 7,
                "dock" to "MISSING",
            ),
            defaults,
        )

        assertTrue(decoded is ProtocolSettingsDecodeResult.Current)
        assertEquals(CarPlaySettings.MAX_DISPLAY_SCALE_TENTHS, decoded.value.displayScaleTenths)
        assertEquals(defaults.model, decoded.value.model)
        assertEquals(defaults.dock, decoded.value.dock)
    }
}
