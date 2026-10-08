package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.airplay.VideoCodec
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class VideoDecodeQueueTest {
    @Test fun largeAccessUnitIsCopiedAcrossAvailableCodecBuffers() {
        val source = ByteArray(10) { it.toByte() }
        val output = ArrayList<Byte>()
        var sourceOffset = 0

        repeat(3) {
            val input = ByteBuffer.allocate(4)
            val written = writeVideoAccessUnitChunk(source, sourceOffset, input)
            sourceOffset += written
            input.flip()
            repeat(written) { output += input.get() }
        }

        assertEquals(source.size, sourceOffset)
        assertArrayEquals(source, output.toByteArray())
    }

    @Test fun defaultQueueAbsorbsNormalTransportBursts() {
        val queue = VideoDecodeQueue()
        repeat(30) { index ->
            queue.offer(VideoJob.Frame(byteArrayOf(index.toByte())))
        }

        repeat(30) { index ->
            assertArrayEquals(
                byteArrayOf(index.toByte()),
                (queue.poll(0) as VideoJob.Frame).nalus,
            )
        }
        assertNull(queue.poll(0))
    }

    @Test fun lostReferenceChainWaitsForSuccessfullyQueuedKeyframe() {
        val chain = VideoReferenceChain()
        val predicted = byteArrayOf(0, 0, 0, 1, 0x41, 1)
        val idr = byteArrayOf(0, 0, 0, 1, 0x65, 1)
        assertFalse(chain.accepts(predicted, VideoCodec.H264))
        assertTrue(chain.accepts(idr, VideoCodec.H264))
        assertTrue(chain.needsKeyFrame) // Receiving it is insufficient if the codec is still busy.
        chain.onQueued()
        assertTrue(chain.accepts(predicted, VideoCodec.H264))
        chain.reset()
        assertFalse(chain.accepts(predicted, VideoCodec.H264))
    }

    @Test fun overflowPreservesConfigurationAndResetsBeforeNewReferenceChain() {
        val queue = VideoDecodeQueue(maxFrames = 2)
        val config = VideoJob.Config(VideoCodec.H264, byteArrayOf(1))
        val surface = VideoJob.SurfaceChanged(null)
        queue.offer(config)
        queue.offer(VideoJob.Frame(byteArrayOf(1)))
        queue.offer(surface)
        queue.offer(VideoJob.Frame(byteArrayOf(2)))
        queue.offer(VideoJob.Frame(byteArrayOf(3)))
        assertSame(config, queue.poll(0))
        assertSame(surface, queue.poll(0))
        assertEquals(VideoJob.Resync, queue.poll(0))
        assertArrayEquals(byteArrayOf(3), (queue.poll(0) as VideoJob.Frame).nalus)
        assertNull(queue.poll(0))
    }

    @Test fun byteBudgetAlsoTriggersRecoveryAndRejectsOversizedFrame() {
        val queue = VideoDecodeQueue(maxFrames = 8, maxBytes = 5)
        queue.offer(VideoJob.Frame(ByteArray(3)))
        queue.offer(VideoJob.Frame(ByteArray(3)))
        assertEquals(VideoJob.Resync, queue.poll(0))
        assertEquals(3, (queue.poll(0) as VideoJob.Frame).nalus.size)
        queue.offer(VideoJob.Frame(ByteArray(6)))
        assertEquals(VideoJob.Resync, queue.poll(0))
        assertNull(queue.poll(0))
    }

    @Test fun consumedFramesReleaseCountAndByteBudget() {
        val queue = VideoDecodeQueue(maxFrames = 2, maxBytes = 4)
        val first = VideoJob.Frame(ByteArray(3))
        val second = VideoJob.Frame(ByteArray(3))
        val third = VideoJob.Frame(ByteArray(1))
        queue.offer(first)
        assertSame(first, queue.poll(0))

        queue.offer(second)
        queue.offer(third)

        assertSame(second, queue.poll(0))
        assertSame(third, queue.poll(0))
        assertNull(queue.poll(0))
    }

    @Test fun fullOutputMustBeDrainedWhileRetryingTheSameInput() {
        var heldOutputs = 2
        var dequeues = 0
        val submitted = mutableListOf<Int>()
        for (frame in 1..3) {
            val index = VideoInputPump.acquire(
                running = { true },
                drain = { if (heldOutputs > 0) heldOutputs-- },
                dequeue = { dequeues++; if (heldOutputs > 0) -1 else 0 },
            )
            assertEquals(0, index)
            submitted.add(frame)
            heldOutputs = 2
        }
        assertEquals(listOf(1, 2, 3), submitted)
        assertEquals(6, dequeues)
    }

    @Test fun stalledDecoderHasFiniteWaitAndShutdownCancelsImmediately() {
        var time = 0L
        var attempts = 0
        assertEquals(-1, VideoInputPump.acquire(
            running = { true }, drain = {}, dequeue = { attempts++; -1 },
            nanoTime = { time.also { time += 10 } }, timeoutNs = 30,
        ))
        assertEquals(3, attempts)
        assertEquals(-1, VideoInputPump.acquire(running = { false }, drain = { fail() }, dequeue = { fail(); 0 }))
    }
}
