package com.shilapi.xcertplay.media

import org.junit.Assert.*
import org.junit.Test

class MainMediaAudioBufferTest {
    @Test fun durationBoundsStepsAndRoundingMatchTheSettings() {
        assertEquals(100, MainMediaAudioBuffer.sanitizeDurationMs(Int.MIN_VALUE))
        assertEquals(100, MainMediaAudioBuffer.sanitizeDurationMs(149))
        assertEquals(200, MainMediaAudioBuffer.sanitizeDurationMs(150))
        assertEquals(1000, MainMediaAudioBuffer.sanitizeDurationMs(Int.MAX_VALUE))
        for (duration in 100..1000 step 100) {
            assertEquals(duration, MainMediaAudioBuffer.sanitizeDurationMs(duration))
            val plan = MainMediaAudioBuffer.plan(true, duration, 48_000, 2, 7680)
            assertEquals(192 * duration, plan.startBytes)
            assertEquals(192 * (duration + 200), plan.trackBufferBytes)
        }
    }

    @Test fun pcmCapacityPreservesTheSystemMinimumAndDoesNotOverflow() {
        assertEquals(96_000, MainMediaAudioBuffer.bufferSizeBytes(500, 48_000, 2, 16384))
        assertEquals(24_000, MainMediaAudioBuffer.bufferSizeBytes(100, 8_000, 1, 24_000))
        assertEquals(Int.MAX_VALUE, MainMediaAudioBuffer.bufferSizeBytes(
            1000, Int.MAX_VALUE, Int.MAX_VALUE, 1))
        for ((rate, channels, minimum) in listOf(Triple(0, 2, 1), Triple(1, 0, 1), Triple(1, 1, 0))) {
            assertThrows(IllegalArgumentException::class.java) {
                MainMediaAudioBuffer.bufferSizeBytes(100, rate, channels, minimum)
            }
        }
    }

    @Test fun callsSiriNavigationAndAlternateAudioKeepTheExistingBuffer() {
        for (type in listOf(100, 101, 102)) {
            for (purpose in listOf("media", "default", "compatibility", "alert", "telephony", "speechrecognition")) {
                val main = MainMediaAudioBuffer.isMainMedia(purpose, type)
                assertEquals(purpose == "media" && type != 101, main)
                if (!main) {
                    assertEquals(MainMediaAudioBuffer.Plan(16384, 4096),
                        MainMediaAudioBuffer.plan(false, 1000, 16000, 1, 1280))
                }
            }
        }
        assertTrue(MainMediaAudioBuffer.isMainMedia("MEDIA", 102))
    }

    @Test fun startThresholdFitsSmallUnknownAndNormalDeviceBuffers() {
        assertEquals(98_000, MainMediaAudioBuffer.startBytesFor(192_000, 100_000, 2000, 4))
        assertEquals(57_600, MainMediaAudioBuffer.startBytesFor(57_600, 134_400, 2048, 4))
        assertEquals(57_600, MainMediaAudioBuffer.startBytesFor(57_600, 0, 2048, 4))
        assertEquals(4, MainMediaAudioBuffer.startBytesFor(57_600, 1024, 2048, 4))
    }

    @Test fun rebufferRequiresMainMediaAndDrainedHardwareAndInputQueues() {
        val progress = AudioBufferProgress(4)
        progress.written(4000)
        assertFalse(progress.shouldRebuffer(true, true, true, true, 999))
        assertFalse(progress.shouldRebuffer(true, true, true, false, 1000))
        assertFalse(progress.shouldRebuffer(true, true, false, true, 1000))
        assertFalse(progress.shouldRebuffer(false, true, true, true, 1000))
        assertFalse(progress.shouldRebuffer(true, false, true, true, 1000))
        assertTrue(progress.shouldRebuffer(true, true, true, true, 1000))
        progress.written(400)
        assertEquals(400, progress.queuedBytes(1000))
        assertFalse(progress.shouldRebuffer(true, true, true, true, 1000))
    }

    @Test fun unsignedPlaybackHeadWrapAndPausePreserveQueuedPcm() {
        val progress = AudioBufferProgress(2)
        repeat(8) { progress.written(1_073_741_824) }
        progress.written(40)
        assertEquals(42, progress.queuedBytes(-1))
        assertEquals(40, progress.queuedBytes(0))
        assertEquals(40, progress.queuedBytes(0))
        assertEquals(0, progress.queuedBytes(20))
    }
}
