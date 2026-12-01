package com.geekplay.airplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.MainMediaAudioBuffer
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioStreamTest {
    @Test
    fun defaultReorderDeadlineFitsInsideOneThirdOfTheMainMediaPrebuffer() {
        val buffer = AudioRtpReorderBuffer<String>()

        assertTrue(
            buffer.maximumWaitDurationNanos <=
                TimeUnit.MILLISECONDS.toNanos(
                    MainMediaAudioBuffer.MIN_DURATION_MS.toLong(),
                ) / 3L,
        )
    }

    @Test
    fun defaultReorderDeadlineReleasesTheGap() {
        val buffer = AudioRtpReorderBuffer<String>()
        buffer.offer(10, "10", nowNs = 1L)
        assertEquals("10", buffer.pollReady())
        buffer.offer(12, "12", nowNs = 2L)

        val deadline = 2L + buffer.maximumWaitDurationNanos
        val expired = buffer.tick(deadline)

        assertEquals(1, expired.skippedPackets)
        assertEquals("12", buffer.pollReady())
        assertFalse(buffer.hasPendingGap)
    }

    @Test
    fun negotiatedAacFormatBitsSelectTheExactClockRate() {
        assertEquals(
            Triple(AudioCodecKind.AAC_LC, 44_100, 2),
            AudioStreamCodec.fromFormatBits(0x400000L, payloadType = 102).let {
                Triple(it.codec, it.sampleRate, it.channels)
            },
        )
        assertEquals(
            Triple(AudioCodecKind.AAC_LC, 48_000, 2),
            AudioStreamCodec.fromFormatBits(0x800000L, payloadType = 102).let {
                Triple(it.codec, it.sampleRate, it.channels)
            },
        )
    }

    @Test
    fun negotiatedPcmFormatBitsSelectTheExactRateAndChannels() {
        assertEquals(
            Triple(AudioCodecKind.LPCM, 16_000, 1),
            AudioStreamCodec.fromFormatBits(0x10L, payloadType = 100).let {
                Triple(it.codec, it.sampleRate, it.channels)
            },
        )
        assertEquals(
            Triple(AudioCodecKind.LPCM, 48_000, 2),
            AudioStreamCodec.fromFormatBits(0x8000L, payloadType = 100).let {
                Triple(it.codec, it.sampleRate, it.channels)
            },
        )
    }

    @Test
    fun encodesAirPlayRetransmitRequest() {
        assertArrayEquals(
            byteArrayOf(
                0x80.toByte(),
                0xd5.toByte(),
                0x12,
                0x34,
                0xab.toByte(),
                0xcd.toByte(),
                0x00,
                0x12,
            ),
            audioRetransmitRequest(
                requestSequence = 0x1234,
                firstMissingSequence = 0xabcd,
                missingCount = 18,
            ),
        )
    }

    @Test
    fun rejectsInvalidRetransmitRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            audioRetransmitRequest(
                requestSequence = 0,
                firstMissingSequence = 0,
                missingCount = 0,
            )
        }
    }

    @Test
    fun missingPacketsAreRequestedAndReleasedInSequence() {
        val buffer = AudioRtpReorderBuffer<String>()

        buffer.offer(10, "10", 1)
        assertEquals(listOf("10"), buffer.drainReadyForTest())
        val gap = buffer.offer(13, "13", 2)
        assertTrue(buffer.drainReadyForTest().isEmpty())
        assertEquals(AudioRtpResendRequest(11, 2), gap.resend)
        assertTrue(buffer.hasPendingGap)

        val partialRecovery = buffer.offer(12, "12", 3)
        assertTrue(buffer.drainReadyForTest().isEmpty())
        assertNull(partialRecovery.resend)
        val recovered = buffer.offer(11, "11", 4)
        assertEquals(listOf("11", "12", "13"), buffer.drainReadyForTest())
        assertNull(recovered.resend)
        assertFalse(buffer.hasPendingGap)
    }

    @Test
    fun recoveredGapImmediatelyRequestsFollowingGap() {
        val buffer = AudioRtpReorderBuffer<String>()

        buffer.offer(10, "10", 1)
        assertEquals(listOf("10"), buffer.drainReadyForTest())
        assertEquals(
            AudioRtpResendRequest(11, 2),
            buffer.offer(13, "13", 2).resend,
        )
        assertNull(buffer.offer(15, "15", 3).resend)
        buffer.offer(12, "12", 4)
        assertTrue(buffer.drainReadyForTest().isEmpty())

        val recovered = buffer.offer(11, "11", 5)

        assertEquals(listOf("11", "12", "13"), buffer.drainReadyForTest())
        assertEquals(AudioRtpResendRequest(14, 1), recovered.resend)
        assertTrue(buffer.hasPendingGap)
    }

    @Test
    fun sequenceWrapIsOrderedWithoutDroppingPackets() {
        val buffer = AudioRtpReorderBuffer<Int>()

        buffer.offer(65_535, 65_535, 1)
        assertEquals(listOf(65_535), buffer.drainReadyForTest())
        assertEquals(
            AudioRtpResendRequest(0, 1),
            buffer.offer(1, 1, 2).resend,
        )
        buffer.offer(0, 0, 3)
        assertEquals(listOf(0, 1), buffer.drainReadyForTest())
    }

    @Test
    fun expiredGapSkipsOnlyMissingPackets() {
        val buffer = AudioRtpReorderBuffer<String>(
            maximumWaitNanos = 60,
        )

        buffer.offer(20, "20", 1)
        assertEquals("20", buffer.pollReady())
        buffer.offer(23, "23", 2)
        val expired = buffer.tick(62)

        assertEquals(2, expired.skippedPackets)
        assertEquals(listOf("23"), buffer.drainReadyForTest())
        assertFalse(buffer.hasPendingGap)
    }

    @Test
    fun inOrderPacketsReuseTheSharedNoControlUpdate() {
        val buffer = AudioRtpReorderBuffer<Int>()

        val first = buffer.offer(100, 100, 1)
        assertEquals(100, buffer.pollReady())
        val second = buffer.offer(101, 101, 2)
        assertEquals(101, buffer.pollReady())

        assertTrue(first === AudioRtpReorderUpdate.NONE)
        assertTrue(second === AudioRtpReorderUpdate.NONE)
        assertNull(buffer.pollReady())
    }

    @Test
    fun lateDuplicateDoesNotEnterTheReadyQueue() {
        val buffer = AudioRtpReorderBuffer<String>()
        buffer.offer(10, "first", 1)
        assertEquals("first", buffer.pollReady())

        val late = buffer.offer(10, "duplicate", 2)

        assertTrue(late === AudioRtpReorderUpdate.LATE)
        assertFalse(late.accepted)
        assertNull(buffer.pollReady())
    }

    @Test
    fun duplicatePendingSequenceKeepsTheFirstPacket() {
        val buffer = AudioRtpReorderBuffer<String>()
        buffer.offer(10, "10", 1)
        assertEquals("10", buffer.pollReady())
        val first = buffer.offer(12, "first-12", 2)
        val duplicate = buffer.offer(12, "duplicate-12", 3)

        assertTrue(first.accepted)
        assertTrue(duplicate === AudioRtpReorderUpdate.DUPLICATE)
        assertFalse(duplicate.accepted)

        buffer.offer(11, "11", 4)
        assertEquals(listOf("11", "first-12"), buffer.drainReadyForTest())
    }

    @Test
    fun sustainedInOrderStreamUsesNoPerPacketControlResultAllocation() {
        val buffer = AudioRtpReorderBuffer<Int>()
        val packetCount = 100_000

        repeat(packetCount) { index ->
            val sequence = index and 0xffff
            assertTrue(
                buffer.offer(sequence, index, index.toLong()) ===
                    AudioRtpReorderUpdate.NONE,
            )
            assertEquals(index, buffer.pollReady())
        }

        assertFalse(buffer.hasPendingGap)
        assertNull(buffer.pollReady())
    }

    @Test
    fun clearReleasesReadyAndPendingValuesAndResetsSequenceState() {
        val buffer = AudioRtpReorderBuffer<String>()
        buffer.offer(10, "ready-10", 1)
        buffer.offer(12, "pending-12", 2)
        val released = mutableListOf<String>()

        buffer.clear(released::add)

        assertEquals(setOf("ready-10", "pending-12"), released.toSet())
        assertFalse(buffer.hasPendingGap)
        assertNull(buffer.expectedSequence)
        buffer.offer(100, "new-100", 3)
        assertEquals("new-100", buffer.pollReady())
    }

    private fun <T : Any> AudioRtpReorderBuffer<T>.drainReadyForTest(): List<T> =
        buildList {
            while (true) add(pollReady() ?: break)
        }
}
