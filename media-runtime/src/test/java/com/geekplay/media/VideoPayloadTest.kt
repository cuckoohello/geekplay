package com.geekplay.media

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPayloadTest {
    @Test
    fun carPlayLengthPrefixesThatResembleStartCodesRemainLengthPrefixes() {
        val small = byteArrayOf(0, 0, 0, 1, 9, 0, 0, 0, 2, 0x65, 1)
        val large = ByteArray(260) { 0x33 }.apply {
            this[0] = 0; this[1] = 0; this[2] = 1; this[3] = 0; this[4] = 0x65
        }
        for (data in listOf(small, large)) {
            val pool = VideoPayloadPool()
            val payload = pool.acquire(data.size)
            data.copyInto(payload.bytes)
            val expected = MediaCodecSupport.toAnnexB(data.copyOf(), allowAnnexB = false)
            val converted = MediaCodecSupport.toAnnexB(payload, pool, allowAnnexB = false)
            assertArrayEquals(expected, converted.bytes.copyOf(converted.length))
            assertEquals(data.size, converted.length)
            converted.close()
        }
    }

    @Test
    fun normalFourByteLengthsConvertInPlaceAndIgnoreTheCapacityTail() {
        val pool = VideoPayloadPool()
        val frame = pool.acquire(7)
        val storage = frame.bytes
        storage.fill(0x7f)
        byteArrayOf(0, 0, 0, 3, 0x65, 2, 3).copyInto(storage)
        val converted = MediaCodecSupport.toAnnexB(frame, pool)
        assertSame(frame, converted)
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x65, 2, 3), converted.bytes.copyOf(converted.length))
        assertTrue(VideoSyncGate(VideoCodec.H264).accept(converted.bytes, converted.length))
        converted.close()
        assertThrows(IllegalStateException::class.java) { converted.bytes }
        converted.close()
        assertEquals(16_384, pool.retainedBytes)
        val next = pool.acquire(8)
        assertSame(storage, next.bytes)
        next.close()
    }

    @Test
    fun shortLengthsAndAnnexBPrefixesExpandWithoutCopyingThePadding() {
        val vectors = listOf(
            1 to byteArrayOf(2, 0x65, 7),
            2 to byteArrayOf(0, 2, 0x65, 7),
            4 to byteArrayOf(0, 0, 1, 0x65, 7),
        )
        for ((lengthSize, data) in vectors) {
            val pool = VideoPayloadPool()
            val frame = pool.acquire(data.size)
            frame.bytes.fill(0x33)
            data.copyInto(frame.bytes)
            val result = MediaCodecSupport.toAnnexB(frame, pool, lengthSize)
            assertEquals(6, result.length)
            assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x65, 7), result.bytes.copyOf(result.length))
            assertThrows(IllegalStateException::class.java) { frame.bytes }
            result.close()
        }
    }

    @Test
    fun damagedLengthsDoNotSubmitAValidPrefixAndReturnTheirStorage() {
        for (data in listOf(byteArrayOf(0, 0, 0, 2, 0x65), byteArrayOf(0x7f, -1, -1, -1, 0x65))) {
            val pool = VideoPayloadPool()
            val frame = pool.acquire(data.size)
            data.copyInto(frame.bytes)
            val result = MediaCodecSupport.toAnnexB(frame, pool)
            assertEquals(0, result.length)
            assertEquals(16_384, pool.retainedBytes)
            assertThrows(IllegalStateException::class.java) { frame.bytes }
            result.close()
        }
    }

    @Test
    fun defaultRetentionIsCappedAtEightMiBPerScreenStream() {
        val pool = VideoPayloadPool()
        val frames = List(9) { pool.acquire(1_048_576) }
        frames.forEach(VideoPayload::close)

        assertEquals(8 * 1_048_576, pool.retainedBytes)
    }

    @Test
    fun retentionIsBoundedByBothBytesAndBucketCount() {
        val pool = VideoPayloadPool(maxPerBucket = 2, maxRetainedBytes = 32_768)
        val frames = List(3) { pool.acquire(100) }
        frames.forEach(VideoPayload::close)
        assertEquals(32_768, pool.retainedBytes)
        val large = pool.acquire(70_000)
        large.close()
        assertEquals(32_768, pool.retainedBytes)
    }

    @Test
    fun decoderBackpressureOwnsTheFrameUntilCopyOrClear() {
        val pool = VideoPayloadPool()
        val frame = pool.acquire(5)
        val storage = frame.bytes
        byteArrayOf(0, 0, 0, 1, 0x65).copyInto(storage)
        var accepted = false
        var copied = ByteArray(0)
        val pump = CodecDecodePump(object : CodecDecodePump.Port {
            override fun drain() = Unit
            override fun queue(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long): Boolean {
                if (!accepted) return false
                copied = bytes.copyOfRange(offset, offset + length)
                return true
            }
        }, frame::close)
        pump.submit(storage, 0, frame.length, 10)
        pump.tick()
        assertEquals(0, pool.retainedBytes)
        val other = pool.acquire(5)
        assertNotSame(storage, other.bytes)
        accepted = true
        pump.tick()
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x65), copied)
        assertFalse(pump.hasPending)
        assertEquals(16_384, pool.retainedBytes)
        other.close()
        val pending = pool.acquire(5)
        val second = CodecDecodePump(object : CodecDecodePump.Port {
            override fun drain() = Unit
            override fun queue(bytes: ByteArray, offset: Int, length: Int, presentationTimeUs: Long) = false
        }, pending::close)
        second.submit(pending.bytes, 0, pending.length, 20)
        second.clear()
        second.clear()
        assertEquals(32_768, pool.retainedBytes)
    }

    @Test
    fun closingAFullQueueReleasesQueuedAndBlockedProducerFrames() {
        val pool = VideoPayloadPool()
        val queue = VideoWorkQueue<VideoPayload>(1, VideoPayload::close)
        val first = pool.acquire(5)
        val second = pool.acquire(5)
        assertTrue(queue.frame(first))
        val entered = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val accepted = worker.submit<Boolean> {
                entered.countDown()
                val result = queue.frame(second)
                if (!result) second.close()
                result
            }
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            queue.close()
            assertFalse(accepted.get(2, TimeUnit.SECONDS))
            assertEquals(32_768, pool.retainedBytes)
            assertThrows(IllegalStateException::class.java) { first.bytes }
        } finally {
            worker.shutdownNow()
            queue.close()
        }
    }
}
