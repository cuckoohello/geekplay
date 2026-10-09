package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayAudioAdvertisementTest {
    private val base = AirPlayConfig(
        deviceName = "test",
        deviceId = "02:00:00:00:00:02",
        btMac = "02:00:00:00:00:02",
        sourceVersion = "366.0",
        main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
        microphone = true,
    )

    @Test
    fun reportsTheExactCarPlayAudioTypesServedByInfo() {
        val advertisement = AirPlayAudioAdvertisementReader.fromInfo(
            AirPlayInfoPlist.build(base),
        )

        assertEquals(10, advertisement.formatCount)
        assertEquals(9, advertisement.latencyCount)
        assertTrue(advertisement.outputAudioTypes.containsAll(
            listOf("media", "telephony", "speechRecognition"),
        ))
        assertEquals(
            listOf("compatibility", "default", "telephony", "speechRecognition"),
            advertisement.inputAudioTypes,
        )
    }

    @Test
    fun bluetoothMediaAndPhoneKeepFallbackAndSiriFormats() {
        val advertisement = AirPlayAudioAdvertisementReader.fromInfo(
            AirPlayInfoPlist.build(
                base.copy(
                    mediaAudioTransport = AudioTransportMode.BLUETOOTH,
                    phoneAudioTransport = AudioTransportMode.BLUETOOTH,
                ),
            ),
        )

        assertEquals(
            listOf("compatibility", "type-101", "default", "speechRecognition"),
            advertisement.outputAudioTypes,
        )
        assertEquals(
            listOf("compatibility", "default", "speechRecognition"),
            advertisement.inputAudioTypes,
        )
        assertEquals(6, advertisement.formatCount)
        assertEquals(9, advertisement.latencyCount)
    }
}
