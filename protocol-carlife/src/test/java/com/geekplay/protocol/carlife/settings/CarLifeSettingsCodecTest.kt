package com.geekplay.protocol.carlife.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeSettingsCodecTest {
    @Test
    fun missingValueDefaultsToProjectionAudio() {
        val decoded = CarLifeSettingsCodec.decode(emptyMap<String, Any>())
        assertEquals(
            CarLifeSettings(carBluetoothAudioEnabled = false),
            (decoded as ProtocolSettingsDecodeResult.Current).value,
        )
    }

    @Test
    fun bluetoothAudioRoundTripsThroughTheSharedSchema() {
        val settings = CarLifeSettings(carBluetoothAudioEnabled = true)
        val encoded = CarLifeSettingsCodec.encode(settings)
        assertTrue(encoded.getValue("car_bluetooth_audio_enabled") as Boolean)

        val decoded = CarLifeSettingsCodec.decode(encoded)
        assertEquals(
            settings,
            (decoded as ProtocolSettingsDecodeResult.Current).value,
        )
    }

    @Test
    fun invalidStoredValueFallsBackToProjectionAudio() {
        val decoded = CarLifeSettingsCodec.decode(
            mapOf("car_bluetooth_audio_enabled" to "not-a-boolean"),
        )
        assertFalse(
            (decoded as ProtocolSettingsDecodeResult.Current)
                .value.carBluetoothAudioEnabled,
        )
    }

    @Test
    fun videoScaleRoundTripsAndSnapsLegacyValuesToTheNearestTier() {
        val encoded = CarLifeSettingsCodec.encode(
            CarLifeSettings(videoScaleTenths = 7),
        )
        assertEquals(8, encoded.getValue("video_scale_tenths"))

        val decoded = CarLifeSettingsCodec.decode(encoded)
        assertEquals(
            8,
            (decoded as ProtocolSettingsDecodeResult.Current).value.videoScaleTenths,
        )
    }

    @Test
    fun missingVideoScaleDefaultsToNativeResolution() {
        val decoded = CarLifeSettingsCodec.decode(emptyMap<String, Any>())
        assertEquals(
            CarLifeSettings.DEFAULT_VIDEO_SCALE_TENTHS,
            (decoded as ProtocolSettingsDecodeResult.Current).value.videoScaleTenths,
        )
    }
}
