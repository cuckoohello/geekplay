package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDuckingTest {
    @Test
    fun duckParsesDecibelLevelAndRampDuration() {
        val request = AudioDuckRequest.duck(mapOf("volume" to -13.98, "durationMs" to 300))

        assertEquals(0.2f, request.level, 0.001f)
        assertEquals(300L, request.rampMillis)
    }

    @Test
    fun duckDefaultsAndClampsMissingOrNonsensicalValues() {
        assertEquals(MediaDucking.DEFAULT_LEVEL, AudioDuckRequest.duck(emptyMap()).level, 0.0001f)
        assertEquals(MediaDucking.DEFAULT_RAMP_MILLIS, AudioDuckRequest.duck(emptyMap()).rampMillis)
        assertEquals(MediaDucking.MIN_RAMP_MILLIS, AudioDuckRequest.duck(mapOf("durationMs" to 0)).rampMillis)
        assertEquals(MediaDucking.MAX_RAMP_MILLIS, AudioDuckRequest.duck(mapOf("durationMs" to 5_000)).rampMillis)
        assertEquals(MediaDucking.DEFAULT_LEVEL, AudioDuckRequest.duck(mapOf("volume" to 3)).level, 0.0001f)
    }

    @Test
    fun duckRampsDownAndHoldsTheLevel() {
        val ducking = MediaDucking()
        val level = MediaDucking.DEFAULT_LEVEL

        ducking.duck(AudioDuckRequest(level, 250), nowNs = 0L)

        assertEquals(1f, ducking.gain(0L), 0.0001f)
        assertEquals(1f + (level - 1f) * 0.5f, ducking.gain(125_000_000L), 0.001f)
        assertEquals(level, ducking.gain(250_000_000L), 0.0001f)
        assertTrue(ducking.ducked)
    }

    @Test
    fun unduckRampsBackToFullVolume() {
        val ducking = MediaDucking()
        val level = MediaDucking.DEFAULT_LEVEL
        ducking.duck(AudioDuckRequest(level, 20), nowNs = 0L)
        assertEquals(level, ducking.gain(1_000_000_000L), 0.0001f)

        ducking.unduck(AudioDuckRequest.unduck(emptyMap()), nowNs = 1_000_000_000L)

        assertEquals(level, ducking.gain(1_000_000_000L), 0.0001f)
        assertEquals(1f, ducking.gain(1_250_000_000L), 0.0001f)
        assertFalse(ducking.ducked)
    }

    @Test
    fun missingUnduckReturnsToFullVolumeAfterTheTimeout() {
        val ducking = MediaDucking()
        ducking.duck(AudioDuckRequest(MediaDucking.DEFAULT_LEVEL, 20), nowNs = 0L)

        ducking.gain(MediaDucking.TIMEOUT_NS)
        assertEquals(1f, ducking.gain(MediaDucking.TIMEOUT_NS + 250_000_000L), 0.0001f)
    }

    @Test
    fun resetCutsAnyRampToFullVolume() {
        val ducking = MediaDucking()
        ducking.duck(AudioDuckRequest(MediaDucking.DEFAULT_LEVEL, 250), nowNs = 0L)
        ducking.gain(125_000_000L)

        assertTrue(ducking.reset())
        assertEquals(1f, ducking.gain(125_000_000L), 0.0001f)
        assertFalse(ducking.reset())
    }
}
