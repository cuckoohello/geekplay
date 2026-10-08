package com.shilapi.xcertplay.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockingDuplexByteStreamTest {
    @Test
    fun defaultDirectReadCopiesDataAtRequestedOffset() {
        val stream = LegacyStream(byteArrayOf(1, 2, 3))
        val target = ByteArray(5)

        val read = stream.recvInto(target, offset = 1, maxBytes = 3, timeoutMillis = 100)

        assertEquals(3, read)
        assertArrayEquals(byteArrayOf(0, 1, 2, 3, 0), target)
    }

    @Test
    fun defaultDirectReadPreservesTimeoutAndEof() {
        assertNull(LegacyStream(null).recvInto(ByteArray(1), 0, 1, 100))
        assertEquals(0, LegacyStream(ByteArray(0)).recvInto(ByteArray(1), 0, 1, 100))
    }

    private class LegacyStream(
        private val response: ByteArray?,
    ) : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = response
        override fun close() = Unit
    }
}
