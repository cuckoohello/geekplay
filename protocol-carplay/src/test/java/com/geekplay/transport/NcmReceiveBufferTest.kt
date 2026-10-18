package com.geekplay.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NcmReceiveBufferTest {
    @Test
    fun splitBlockIsReturnedOnlyWhenComplete() {
        val frame = byteArrayOf(1, 2, 3, 4)
        val block = Ntb16Codec.build(frame, 1)
        val buffer = NcmReceiveBuffer(256)

        buffer.append(block, 10)
        assertNull(buffer.poll())
        buffer.append(block.copyOfRange(10, block.size))

        assertArrayEquals(frame, requireNotNull(buffer.poll()).single())
        assertEquals(0, buffer.size)
    }

    @Test
    fun coalescedBlocksAndCompactionPreserveUnreadBytes() {
        val first = Ntb16Codec.build(ByteArray(40) { 1 }, 1)
        val second = Ntb16Codec.build(ByteArray(40) { 2 }, 2)
        val buffer = NcmReceiveBuffer(first.size + second.size)

        buffer.append(first + second.copyOfRange(0, 20))
        assertArrayEquals(ByteArray(40) { 1 }, requireNotNull(buffer.poll()).single())
        buffer.append(second.copyOfRange(20, second.size))

        assertArrayEquals(ByteArray(40) { 2 }, requireNotNull(buffer.poll()).single())
        assertEquals(0, buffer.size)
    }

    @Test
    fun exactUsbPacketBlockConsumesItsShortPacketPad() {
        val frame = ByteArray(484) { 3 }
        val padded = Ntb16Codec.build(frame, 3)
        assertEquals(513, padded.size)
        val buffer = NcmReceiveBuffer(1_024)

        buffer.append(padded)

        assertArrayEquals(frame, requireNotNull(buffer.poll()).single())
        assertEquals(0, buffer.size)
    }

    @Test
    fun invalidSignaturePadAndOverflowAreRejected() {
        val invalid = ByteArray(28)
        val signature = NcmReceiveBuffer(64)
        signature.append(invalid)
        assertThrows(IllegalArgumentException::class.java, signature::poll)

        val padded = Ntb16Codec.build(ByteArray(484), 1).apply {
            this[lastIndex] = 1
        }
        val pad = NcmReceiveBuffer(1_024)
        pad.append(padded)
        assertThrows(IllegalArgumentException::class.java, pad::poll)

        val bounded = NcmReceiveBuffer(28)
        assertThrows(IllegalArgumentException::class.java) {
            bounded.append(ByteArray(29))
        }
    }
}
