package com.shilapi.xcertplay.carlife

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TcpBlockingDuplexByteStreamTest {
    @Test
    fun repeatedReadsReuseTheConfiguredSocketTimeout() {
        val socket = RecordingSocket(byteArrayOf(1, 2, 3, 4))
        val stream = TcpBlockingDuplexByteStream(socket)
        val received = ByteArray(4)

        assertEquals(2, stream.recvInto(received, 0, 2, 1_000))
        assertEquals(2, stream.recvInto(received, 2, 2, 1_000))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), received)
        assertEquals(listOf(1_000), socket.configuredTimeouts)

        assertEquals(0, stream.recvInto(received, 0, 1, 500))
        assertEquals(listOf(1_000, 500), socket.configuredTimeouts)
    }

    private class RecordingSocket(bytes: ByteArray) : Socket() {
        private val source = ByteArrayInputStream(bytes)
        private val sink = ByteArrayOutputStream()
        val configuredTimeouts = mutableListOf<Int>()

        override fun getInputStream(): InputStream = source

        override fun getOutputStream(): OutputStream = sink

        override fun setSoTimeout(timeout: Int) {
            configuredTimeouts += timeout
        }
    }
}
