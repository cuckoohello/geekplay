package com.geekplay.media

import com.geekplay.media.AudioPayload
import com.geekplay.media.AudioPayloadPool
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PooledAudioPacketQueueTest {
    @Test
    fun preservesFifoAndReusesReleasedSlots() {
        val queue = PooledAudioPacketQueue(2)
        val pool = AudioPayloadPool(3, 8)
        val firstPayload = pool.payload(1)
        val secondPayload = pool.payload(2)
        assertTrue(queue.offer(firstPayload, 10))
        assertTrue(queue.offer(secondPayload, 20))

        val first = requireNotNull(queue.poll(0))
        assertSame(firstPayload, first.payload)
        assertEquals(10, first.sample)
        first.payload?.close()
        queue.release(first)

        val second = requireNotNull(queue.poll(0))
        assertSame(secondPayload, second.payload)
        assertEquals(20, second.sample)
        second.payload?.close()
        queue.release(second)

        assertTrue(queue.offer(pool.payload(3), 30))
        val reused = requireNotNull(queue.poll(0))
        assertTrue(reused === first || reused === second)
        assertArrayEquals(byteArrayOf(3), reused.payload?.bytes?.copyOf(1))
        reused.payload?.close()
        queue.release(reused)
        assertTrue(queue.isEmpty())
        assertEquals(3, pool.available)
    }

    @Test
    fun fullQueueDropsNewestWithoutDisplacingReadyPackets() {
        val queue = PooledAudioPacketQueue(2)
        val pool = AudioPayloadPool(3, 8)
        assertTrue(queue.offer(pool.payload(1), 1))
        assertTrue(queue.offer(pool.payload(2), 2))

        val rejected = pool.payload(3)
        assertFalse(queue.offer(rejected, 3))
        rejected.close()

        val first = requireNotNull(queue.poll(0))
        val second = requireNotNull(queue.poll(0))
        assertEquals(1, first.sample)
        assertEquals(2, second.sample)
        first.payload?.close()
        second.payload?.close()
        queue.release(first)
        queue.release(second)
        assertEquals(3, pool.available)
    }

    @Test
    fun clearReturnsEveryReadySlotToThePool() {
        val queue = PooledAudioPacketQueue(3)
        val pool = AudioPayloadPool(4, 8)
        repeat(3) { assertTrue(queue.offer(pool.payload(it), it)) }

        queue.clear()

        assertTrue(queue.isEmpty())
        assertEquals(4, pool.available)
        repeat(3) { assertTrue(queue.offer(pool.payload(it), it)) }
        val rejected = pool.payload(9)
        assertFalse(queue.offer(rejected, 9))
        rejected.close()
        queue.clear()
        assertEquals(4, pool.available)
    }

    @Test
    fun releaseClearsReferencesAndRejectsDoubleRelease() {
        val queue = PooledAudioPacketQueue(1)
        val pool = AudioPayloadPool(1, 8)
        assertTrue(queue.offer(pool.payload(7), 7))
        val slot = requireNotNull(queue.poll(0))

        slot.payload?.close()
        queue.release(slot)

        assertNull(slot.payload)
        assertEquals(0, slot.sample)
        assertThrows(IllegalStateException::class.java) {
            queue.release(slot)
        }
        assertEquals(1, pool.available)
    }

    private fun AudioPayloadPool.payload(value: Int): AudioPayload =
        acquire().also { payload ->
            payload.storage[0] = value.toByte()
            payload.complete(1)
        }
}
