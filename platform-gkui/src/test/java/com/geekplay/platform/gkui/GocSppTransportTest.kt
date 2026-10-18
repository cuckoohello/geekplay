package com.geekplay.platform.gkui

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GocSppTransportTest {
    @Test
    fun encodesServiceAndNormalizedAddressInThirteenByteHandshake() {
        assertEquals(
            "AABBCCDDEEFF",
            GocSppTransport.normalizeBluetoothAddress("aa:bb:cc:dd:ee:ff"),
        )
        val iap2 = GocSppTransport.serviceHandshake(
            "AABBCCDDEEFF",
            GocRfcommService.IAP2,
        )
        val serial = GocSppTransport.serviceHandshake(
            "AABBCCDDEEFF",
            GocRfcommService.SERIAL_PORT,
        )

        assertEquals(13, iap2.size)
        assertEquals(1, iap2[0].toInt())
        assertEquals(2, serial[0].toInt())
        assertArrayEquals(
            "AABBCCDDEEFF".toByteArray(Charsets.US_ASCII),
            iap2.copyOfRange(1, iap2.size),
        )
    }

    @Test
    fun writesAndFlushesHandshakeBeforePayload() {
        val socket = FakeGocSppSocket(byteArrayOf(0x11, 0x22, 0x33))
        val transport = connect(socket)

        assertEquals(GocSppTransport.SOCKET_NAME, socket.connectedSocketName)
        assertEquals(1, socket.output.flushCount)
        assertArrayEquals(
            byteArrayOf(1) + "AABBCCDDEEFF".toByteArray(Charsets.US_ASCII),
            socket.output.writes.single(),
        )

        transport.send(byteArrayOf(0x44, 0x55))

        assertEquals(2, socket.output.flushCount)
        assertArrayEquals(byteArrayOf(0x44, 0x55), socket.output.writes[1])
        assertArrayEquals(byteArrayOf(0x11, 0x22), transport.recv(2, 50))
        assertEquals(50, socket.readTimeoutMillis)
    }

    @Test
    fun malformedAddressFailsBeforeSocketCreation() {
        var socketsCreated = 0

        assertThrows(IllegalArgumentException::class.java) {
            GocSppTransport.connect(
                bluetoothAddress = "AA:BB:CC:DD:EE",
                service = GocRfcommService.IAP2,
                connectAttempts = 1,
                retryDelayMillis = 0,
                socketFactory = {
                    socketsCreated += 1
                    FakeGocSppSocket()
                },
                sleeper = {},
            )
        }

        assertEquals(0, socketsCreated)
    }

    @Test
    fun retriesOnlyWhenReservedSocketIsNotReady() {
        val unavailable = FakeGocSppSocket(
            connectFailure = IOException("connect failed: ENOENT"),
        )
        val connected = FakeGocSppSocket()
        val sockets = ArrayDeque(listOf(unavailable, connected))
        val delays = mutableListOf<Long>()

        val transport = GocSppTransport.connect(
            bluetoothAddress = "AABBCCDDEEFF",
            service = GocRfcommService.IAP2,
            connectAttempts = 2,
            retryDelayMillis = 25,
            socketFactory = { sockets.removeFirst() },
            sleeper = { delays += it },
        )

        assertEquals(1, unavailable.closeCount)
        assertEquals(listOf(25L), delays)
        assertEquals(1, connected.connectCount)
        transport.close()
    }

    @Test
    fun permissionFailureDoesNotRetry() {
        val denied = FakeGocSppSocket(connectFailure = IOException("EACCES"))
        val unused = FakeGocSppSocket()
        val sockets = ArrayDeque(listOf(denied, unused))

        assertThrows(IOException::class.java) {
            GocSppTransport.connect(
                bluetoothAddress = "AABBCCDDEEFF",
                service = GocRfcommService.IAP2,
                connectAttempts = 2,
                retryDelayMillis = 25,
                socketFactory = { sockets.removeFirst() },
                sleeper = { error("permission failure must not retry") },
            )
        }

        assertEquals(1, denied.closeCount)
        assertEquals(0, unused.connectCount)
    }

    @Test
    fun handshakeFailureIsTerminalAndClosesSocket() {
        val failure = IOException("handshake failed")
        val first = FakeGocSppSocket(outputFailure = failure)
        val unused = FakeGocSppSocket()
        val sockets = ArrayDeque(listOf(first, unused))

        val thrown = assertThrows(IOException::class.java) {
            GocSppTransport.connect(
                bluetoothAddress = "AABBCCDDEEFF",
                service = GocRfcommService.IAP2,
                connectAttempts = 2,
                retryDelayMillis = 0,
                socketFactory = { sockets.removeFirst() },
                sleeper = {},
            )
        }

        assertEquals(failure, thrown)
        assertEquals(1, first.closeCount)
        assertEquals(0, unused.connectCount)
    }

    @Test
    fun streamAcquisitionFailureClosesConnectedSocket() {
        var closeCount = 0
        val socket = object : GocSppSocket {
            override val inputStream: InputStream
                get() = throw IOException("input unavailable")
            override val outputStream: OutputStream = RecordingOutputStream(null)

            override fun connectReserved(socketName: String) = Unit

            override fun setReadTimeout(timeoutMillis: Int) = Unit

            override fun close() {
                closeCount += 1
            }
        }

        assertThrows(IOException::class.java) {
            GocSppTransport.connect(
                bluetoothAddress = "AABBCCDDEEFF",
                service = GocRfcommService.IAP2,
                connectAttempts = 1,
                retryDelayMillis = 0,
                socketFactory = { socket },
                sleeper = {},
            )
        }

        assertEquals(1, closeCount)
    }

    @Test
    fun androidFiveWouldBlockErrorsRemainNonTerminalTimeouts() {
        listOf(
            IOException("read failed: EAGAIN (Try again)"),
            IOException("recvfrom failed: EWOULDBLOCK"),
            IOException("wrapped", SocketTimeoutException("timeout")),
        ).forEach { failure ->
            assertTrue(GocSppTransport.isReadTimeout(failure))
        }
        assertTrue(!GocSppTransport.isReadTimeout(IOException("Connection reset")))
    }

    @Test
    fun readTimeoutReturnsNullAndConnectionResetClosesStream() {
        val timeoutSocket = FakeGocSppSocket(
            inputOverride = ThrowingInputStream(IOException("EAGAIN")),
        )
        val timeoutTransport = connect(timeoutSocket)
        assertNull(timeoutTransport.recv(8, 100))
        assertEquals(0, timeoutSocket.closeCount)

        val resetSocket = FakeGocSppSocket(
            inputOverride = ThrowingInputStream(IOException("Connection reset")),
        )
        val resetTransport = connect(resetSocket)
        assertThrows(IOException::class.java) { resetTransport.recv(8, 100) }
        assertEquals(1, resetSocket.closeCount)
    }

    @Test
    fun closeIsIdempotentAndClosedStreamRejectsWrites() {
        val socket = FakeGocSppSocket()
        val transport = connect(socket)

        transport.close()
        transport.close()

        assertEquals(1, socket.closeCount)
        assertTrue(transport.recv(8, 0)!!.isEmpty())
        assertThrows(IOException::class.java) { transport.send(byteArrayOf(1)) }
    }

    private fun connect(socket: FakeGocSppSocket): GocSppTransport =
        GocSppTransport.connect(
            bluetoothAddress = "AA:BB:CC:DD:EE:FF",
            service = GocRfcommService.IAP2,
            connectAttempts = 1,
            retryDelayMillis = 0,
            socketFactory = { socket },
            sleeper = {},
        )

    private class FakeGocSppSocket(
        input: ByteArray = ByteArray(0),
        inputOverride: InputStream? = null,
        private val connectFailure: IOException? = null,
        outputFailure: IOException? = null,
    ) : GocSppSocket {
        override val inputStream: InputStream =
            inputOverride ?: ByteArrayInputStream(input)
        val output = RecordingOutputStream(outputFailure)
        override val outputStream: OutputStream = output
        var connectedSocketName: String? = null
        var connectCount = 0
        var closeCount = 0
        var readTimeoutMillis = -1

        override fun connectReserved(socketName: String) {
            connectCount += 1
            connectedSocketName = socketName
            connectFailure?.let { throw it }
        }

        override fun setReadTimeout(timeoutMillis: Int) {
            readTimeoutMillis = timeoutMillis
        }

        override fun close() {
            closeCount += 1
        }
    }

    private class RecordingOutputStream(
        private val failure: IOException?,
    ) : OutputStream() {
        val writes = mutableListOf<ByteArray>()
        var flushCount = 0

        override fun write(value: Int) {
            write(byteArrayOf(value.toByte()), 0, 1)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            failure?.let { throw it }
            writes += bytes.copyOfRange(offset, offset + length)
        }

        override fun flush() {
            failure?.let { throw it }
            flushCount += 1
        }
    }

    private class ThrowingInputStream(
        private val failure: IOException,
    ) : InputStream() {
        override fun read(): Int = throw failure

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            throw failure
    }
}
