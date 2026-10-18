package com.geekplay.transport

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class BlockingDuplexByteStreamTest {
    @Test
    fun defaultReceiveIntoCopiesTheCompatibilityReceiveResult() {
        val stream = FakeStream(byteArrayOf(1, 2, 3))
        val target = byteArrayOf(9, 9, 9, 9, 9)

        val received = stream.recvInto(target, offset = 1, maxBytes = 3, timeoutMillis = 1_000)

        assertEquals(3, received)
        assertArrayEquals(byteArrayOf(9, 1, 2, 3, 9), target)
    }

    @Test
    fun defaultReceiveIntoPreservesTimeoutAndValidatesTheReceiveContract() {
        assertNull(
            FakeStream(null).recvInto(
                ByteArray(1),
                offset = 0,
                maxBytes = 1,
                timeoutMillis = 1_000,
            ),
        )
        assertThrows(IllegalStateException::class.java) {
            FakeStream(byteArrayOf(1, 2)).recvInto(
                ByteArray(1),
                offset = 0,
                maxBytes = 1,
                timeoutMillis = 1_000,
            )
        }
    }

    private class FakeStream(
        private val response: ByteArray?,
    ) : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = response

        override fun close() = Unit
    }
}
