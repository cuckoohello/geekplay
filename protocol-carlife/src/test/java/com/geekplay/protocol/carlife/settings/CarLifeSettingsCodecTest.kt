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
}
