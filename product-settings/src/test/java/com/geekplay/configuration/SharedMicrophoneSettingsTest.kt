package com.geekplay.configuration

import org.junit.Assert.*
import org.junit.Test

class SharedMicrophoneSettingsTest {
    @Test
    fun oneProductGainRoundTripsAcrossProtocolSelectionAndNeedsSessionRebuild() {
        val defaults = testProductSettings()
        val next = defaults.copy(audio = defaults.audio.copy(microphoneGainPercent = 170))
        val encoded = ProductSettingsCodec.encode(next)
        assertEquals(170, encoded["microphone_gain_percent"])
        assertEquals(170, ProductSettingsCodec.decode(encoded, defaults).audio.microphoneGainPercent)
        assertTrue(evaluateSettingsChange(defaults, next).restartProjection)
        val other = next.projection.selectedMethodByProtocol.keys.first { it != next.projection.selectedProtocol }
        val switched = next.copy(projection = next.projection.withProtocol(other))
        assertEquals(170, ProductSettingsCodec.decode(ProductSettingsCodec.encode(switched), defaults).audio.microphoneGainPercent)
    }
}
