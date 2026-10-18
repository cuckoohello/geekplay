package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MainMediaAudioBufferTest {
    @Test
    fun durationIsClampedAndSnappedToHundredMilliseconds() {
        assertEquals(100, MainMediaAudioBuffer.sanitizeDurationMs(0))
        assertEquals(100, MainMediaAudioBuffer.sanitizeDurationMs(149))
        assertEquals(200, MainMediaAudioBuffer.sanitizeDurationMs(150))
        assertEquals(1000, MainMediaAudioBuffer.sanitizeDurationMs(1500))
    }

    @Test
    fun durationConvertsToPcm16TrackCapacity() {
        assertEquals(96_000, MainMediaAudioBuffer.bufferSizeBytes(500, 48_000, 2, 16_384))
    }

    @Test
    fun mainMediaPlansConfiguredPrebufferWithReceiveHeadroom() {
        for (duration in 100..1000 step 100) {
            val plan = MainMediaAudioBuffer.plan(
                isMainMedia = true,
                durationMs = duration,
                sampleRate = 48_000,
                channelCount = 2,
                minBufferBytes = 7_680,
            )
            assertEquals(192 * duration, plan.startBytes)
            assertEquals(192 * (duration + 400), plan.trackBufferBytes)
        }
    }

    @Test
    fun nonMediaPlanKeepsThePlatformLowLatencyThreshold() {
        assertEquals(
            MainMediaAudioBuffer.Plan(30_720, 7_680),
            MainMediaAudioBuffer.plan(
                isMainMedia = false,
                durationMs = 1_000,
                sampleRate = 16_000,
                channelCount = 1,
                minBufferBytes = 7_680,
            ),
        )
    }

    @Test
    fun systemMinimumRemainsTheLowerBound() {
        assertEquals(24_000, MainMediaAudioBuffer.bufferSizeBytes(100, 8_000, 1, 24_000))
    }

    @Test
    fun startThresholdFitsActualDeviceCapacity() {
        assertEquals(98_000, MainMediaAudioBuffer.startBytesFor(192_000, 100_000, 2_000, 4))
        assertEquals(57_600, MainMediaAudioBuffer.startBytesFor(57_600, 134_400, 2_048, 4))
        assertEquals(57_600, MainMediaAudioBuffer.startBytesFor(57_600, 0, 2_048, 4))
        assertEquals(4, MainMediaAudioBuffer.startBytesFor(57_600, 1_024, 2_048, 4))
    }

    @Test
    fun rebufferRequiresMainMediaAndDrainedHardwareAndInputQueues() {
        val progress = AudioBufferProgress(frameBytes = 4)
        progress.written(4_000)

        assertFalse(progress.shouldRebuffer(true, true, true, true, 999))
        assertFalse(progress.shouldRebuffer(true, true, true, false, 1_000))
        assertFalse(progress.shouldRebuffer(true, true, false, true, 1_000))
        assertFalse(progress.shouldRebuffer(false, true, true, true, 1_000))
        assertFalse(progress.shouldRebuffer(true, false, true, true, 1_000))
        assertTrue(progress.shouldRebuffer(true, true, true, true, 1_000))

        progress.written(400)
        assertEquals(400, progress.queuedBytes(1_000))
        assertFalse(progress.shouldRebuffer(true, true, true, true, 1_000))
    }

    @Test
    fun unsignedPlaybackHeadWrapAndPausePreserveQueuedPcm() {
        val progress = AudioBufferProgress(frameBytes = 2)
        repeat(8) { progress.written(1_073_741_824) }
        progress.written(40)

        assertEquals(42, progress.queuedBytes(-1))
        assertEquals(40, progress.queuedBytes(0))
        assertEquals(40, progress.queuedBytes(0))
        assertEquals(0, progress.queuedBytes(20))
    }

    @Test
    fun retentionRejectsNewPacketsUntilExplicitResume() {
        val gate = AudioRetentionGate()
        assertTrue(gate.startOrResume())
        assertTrue(gate.admit { true })

        gate.requestRetention(true)

        assertFalse(gate.admit { true })
        var clears = 0
        assertEquals(true, gate.applyTransition { clears++ })
        assertEquals(1, clears)
        assertEquals(null, gate.applyTransition { clears++ })
        assertFalse(gate.startOrResume())
        assertEquals(false, gate.applyTransition { clears++ })
        assertTrue(gate.admit { true })

        gate.close()
        assertFalse(gate.admit { true })
    }

    @Test
    fun retentionLinearizesAfterAnInFlightAdmissionAndClearsIt() {
        val gate = AudioRetentionGate()
        gate.startOrResume()
        val insideAdmission = CountDownLatch(1)
        val releaseAdmission = CountDownLatch(1)
        val admitted = CountDownLatch(1)
        val producer = Thread {
            gate.admit {
                insideAdmission.countDown()
                releaseAdmission.await(1, TimeUnit.SECONDS)
                true
            }
            admitted.countDown()
        }.apply { start() }
        assertTrue(insideAdmission.await(1, TimeUnit.SECONDS))
        val retentionReturned = CountDownLatch(1)
        val retention = Thread {
            gate.requestRetention(true)
            retentionReturned.countDown()
        }.apply { start() }

        assertFalse(retentionReturned.await(50, TimeUnit.MILLISECONDS))
        releaseAdmission.countDown()
        assertTrue(admitted.await(1, TimeUnit.SECONDS))
        assertTrue(retentionReturned.await(1, TimeUnit.SECONDS))
        var cleared = false
        assertEquals(true, gate.applyTransition { cleared = true })
        assertTrue(cleared)
        assertFalse(gate.admit { true })

        producer.join()
        retention.join()
    }
}
