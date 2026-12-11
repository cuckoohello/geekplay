package com.geekplay.media

import com.geekplay.media.VideoCodec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDecodeFlowTest {
    @Test
    fun frameQueuePreservesOrderAndAppliesBackpressureWithoutDropping() {
        val queue = VideoWorkQueue<String>(capacity = 2)
        queue.frame("frame-1")
        queue.control("config")
        queue.frame("frame-2")
        val producerStarted = CountDownLatch(1)
        val producerFinished = CountDownLatch(1)
        Thread {
            producerStarted.countDown()
            queue.frame("frame-3")
            producerFinished.countDown()
        }.start()

        assertTrue(producerStarted.await(1, TimeUnit.SECONDS))
        assertFalse(producerFinished.await(50, TimeUnit.MILLISECONDS))
        assertEquals("frame-1", queue.poll(0))
        assertTrue(producerFinished.await(1, TimeUnit.SECONDS))
        assertEquals("config", queue.poll(0))
        assertEquals("frame-2", queue.poll(0))
        assertEquals("frame-3", queue.poll(0))
        assertNull(queue.poll(0))
        queue.close()
    }

    @Test
    fun closeWakesBlockedFrameProducerWithoutEnqueueing() {
        val queue = VideoWorkQueue<Int>(capacity = 1)
        queue.frame(1)
        val returned = AtomicBoolean(false)
        val producer = Thread {
            queue.frame(2)
            returned.set(true)
        }.apply { start() }
        Thread.sleep(50)

        queue.close()
        producer.join(1_000)

        assertFalse(producer.isAlive)
        assertTrue(returned.get())
        assertNull(queue.poll(0))
    }

    @Test
    fun interruptCancelsBlockedFrameProducerWithoutEnqueueing() {
        val queue = VideoWorkQueue<Int>(capacity = 1)
        queue.frame(1)
        val producer = Thread { queue.frame(2) }.apply { start() }
        Thread.sleep(50)

        producer.interrupt()
        producer.join(1_000)

        assertFalse(producer.isAlive)
        assertTrue(producer.isInterrupted)
        assertEquals(1, queue.poll(0))
        assertNull(queue.poll(0))
        queue.close()
    }

    @Test
    fun controlMessagesBypassFrameCapacityButKeepGlobalOrder() {
        val queue = VideoWorkQueue<String>(capacity = 1)
        queue.frame("frame")
        queue.control("wake")
        queue.control("config")

        assertEquals(3, queue.size)
        assertEquals("frame", queue.poll(0))
        assertEquals("wake", queue.poll(0))
        assertEquals("config", queue.poll(0))
        queue.close()
    }

    @Test
    fun discardFramesDropsQueuedFramesButKeepsControlMessages() {
        val discarded = mutableListOf<String>()
        val queue = VideoWorkQueue<String>(capacity = 2) { discarded += it }
        queue.frame("frame-1")
        queue.control("config")
        queue.frame("frame-2")

        assertEquals(2, queue.discardFrames())
        assertEquals(listOf("frame-1", "frame-2"), discarded)
        assertEquals("config", queue.poll(0))
        assertNull(queue.poll(0))
        queue.close()
    }

    @Test
    fun resetGateRequiresNewRandomAccess() {
        val gate = VideoSyncGate(VideoCodec.H264)

        assertTrue(gate.accept(accessUnit(byteArrayOf(0x65, 1))))
        assertTrue(gate.accept(accessUnit(byteArrayOf(0x41, 1))))
        gate.reset()
        assertFalse(gate.accept(accessUnit(byteArrayOf(0x41, 2))))
        assertTrue(gate.accept(accessUnit(byteArrayOf(0x65, 2))))
    }

    @Test
    fun legacyFrameAgeLimitCoversAndroid5() {
        assertEquals(1_000_000_000L, videoFrameAgeLimitNanos(22))
        assertEquals(1_000_000_000L, videoFrameAgeLimitNanos(27))
        assertEquals(250_000_000L, videoFrameAgeLimitNanos(28))
    }

    @Test
    fun cachedCodecBuffersAreLimitedToAndroid5() {
        assertTrue(shouldReuseCachedCodecBuffers(21))
        assertTrue(shouldReuseCachedCodecBuffers(22))
        assertFalse(shouldReuseCachedCodecBuffers(23))
        assertFalse(shouldReuseCachedCodecBuffers(28))
    }

    @Test
    fun codecBufferAtUsesCacheOnlyForValidIndexes() {
        val cached = arrayOf("cached-0", "cached-1")

        assertEquals("cached-1", codecBufferAt(cached, 1) { "fallback" })
        assertEquals("fallback", codecBufferAt(cached, 2) { "fallback" })
        assertEquals("fallback", codecBufferAt<String>(null, 0) { "fallback" })
    }

    @Test
    fun h264GateWaitsForIdrThenAcceptsFollowingPictures() {
        val gate = VideoSyncGate(VideoCodec.H264)

        assertFalse(gate.accept(accessUnit(byteArrayOf(0x41, 1))))
        assertTrue(gate.accept(accessUnit(byteArrayOf(0x65, 1))))
        assertTrue(gate.accept(accessUnit(byteArrayOf(0x41, 2))))
    }

    @Test
    fun hevcGateSkipsRaslPicturesAfterCra() {
        val gate = VideoSyncGate(VideoCodec.H265)

        assertTrue(gate.accept(accessUnit(hevcNal(21))))
        assertFalse(gate.accept(accessUnit(hevcNal(9))))
        assertTrue(gate.accept(accessUnit(hevcNal(1))))
        assertTrue(gate.accept(accessUnit(hevcNal(9))))
    }

    @Test
    fun malformedAccessUnitIsRejectedWithoutNalCopies() {
        val gate = VideoSyncGate(VideoCodec.H265)

        assertThrows(IllegalArgumentException::class.java) {
            gate.accept(byteArrayOf(0, 0, 0, 1))
        }
    }

    private fun accessUnit(nal: ByteArray): ByteArray = byteArrayOf(0, 0, 0, 1) + nal

    private fun hevcNal(type: Int): ByteArray = byteArrayOf((type shl 1).toByte(), 1, 0x55)
}
