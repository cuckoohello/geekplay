package com.geekplay.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UsbMuxReceiveBufferTest {
    @Test
    fun splitFrameIsReturnedOnlyAfterItsPayloadArrives() {
        val buffer = UsbMuxReceiveBuffer(capacity = 128)
        val frame = frame(protocol = 6, word8 = 0x10203040, acknowledgement = 7, payload = byteArrayOf(1, 2, 3))

        buffer.append(frame.copyOfRange(0, 10))
        assertNull(buffer.poll(maxFrameBytes = 64))
        buffer.append(frame.copyOfRange(10, frame.size))

        val parsed = requireNotNull(buffer.poll(maxFrameBytes = 64))
        assertEquals(6, parsed.protocol)
        assertEquals(frame.size, parsed.length)
        assertEquals(0x10203040, parsed.word8)
        assertEquals(1, parsed.sequence)
        assertArrayEquals(byteArrayOf(1, 2, 3), parsed.payload)
        assertEquals(0, buffer.size)
    }

    @Test
    fun coalescedFramesArePolledWithoutReappendingData() {
        val first = frame(0, 2, 3, byteArrayOf(4))
        val second = frame(6, 5, 6, byteArrayOf(7, 8))
        val buffer = UsbMuxReceiveBuffer(capacity = 128)

        buffer.append(first + second)

        assertArrayEquals(byteArrayOf(4), requireNotNull(buffer.poll(64)).payload)
        assertArrayEquals(byteArrayOf(7, 8), requireNotNull(buffer.poll(64)).payload)
        assertNull(buffer.poll(64))
    }

    @Test
    fun consumedPrefixIsCompactedBeforeTheNextAppend() {
        val first = frame(0, 2, 3, ByteArray(20) { 1 })
        val second = frame(6, 5, 6, ByteArray(20) { 2 })
        val buffer = UsbMuxReceiveBuffer(capacity = first.size + second.size)

        buffer.append(first)
        assertArrayEquals(ByteArray(20) { 1 }, requireNotNull(buffer.poll(64)).payload)
        buffer.append(second)

        assertArrayEquals(ByteArray(20) { 2 }, requireNotNull(buffer.poll(64)).payload)
    }

    @Test
    fun invalidLengthAndBufferOverflowAreRejected() {
        val invalid = ByteArray(16).apply { putU32(4, 15) }
        val buffer = UsbMuxReceiveBuffer(capacity = 32)
        buffer.append(invalid)

        assertThrows(IllegalArgumentException::class.java) {
            buffer.poll(maxFrameBytes = 32)
        }

        val bounded = UsbMuxReceiveBuffer(capacity = 16)
        assertThrows(IllegalArgumentException::class.java) {
            bounded.append(ByteArray(17))
        }
    }

    private fun frame(
        protocol: Int,
        word8: Int,
        acknowledgement: Int,
        payload: ByteArray,
    ): ByteArray =
        ByteArray(16 + payload.size).apply {
            putU32(0, protocol)
            putU32(4, size)
            putU32(8, word8)
            putU16(12, 1)
            putU16(14, acknowledgement)
            payload.copyInto(this, 16)
        }

    private fun ByteArray.putU16(offset: Int, value: Int) {
        this[offset] = (value ushr 8).toByte()
        this[offset + 1] = value.toByte()
    }

    private fun ByteArray.putU32(offset: Int, value: Int) {
        this[offset] = (value ushr 24).toByte()
        this[offset + 1] = (value ushr 16).toByte()
        this[offset + 2] = (value ushr 8).toByte()
        this[offset + 3] = value.toByte()
    }
}
