package com.shilapi.xcertplay.transport

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GocSppTransportTest {
    @Test
    fun normalizesPlainAndColonSeparatedBluetoothAddresses() {
        assertEquals(
            "AABBCCDDEEFF",
            GocSppTransport.normalizeBluetoothAddress("aa:bb:cc:dd:ee:ff"),
        )
        assertEquals(
            "0123456789AB",
            GocSppTransport.normalizeBluetoothAddress(" 0123456789ab "),
        )
    }

    @Test
    fun encodesServiceInThirteenByteAddressHandshake() {
        val iap2 = GocSppTransport.serviceHandshake(
            "AABBCCDDEEFF",
            GocRfcommService.IAP2,
        )
        val serialPort = GocSppTransport.serviceHandshake(
            "AABBCCDDEEFF",
            GocRfcommService.SERIAL_PORT,
        )

        assertEquals(13, iap2.size)
        assertEquals(1, iap2[0].toInt())
        assertEquals(2, serialPort[0].toInt())
        assertArrayEquals(
            "AABBCCDDEEFF".toByteArray(Charsets.US_ASCII),
            iap2.copyOfRange(1, iap2.size),
        )
        assertArrayEquals(
            iap2.copyOfRange(1, iap2.size),
            serialPort.copyOfRange(1, serialPort.size),
        )
    }

    @Test
    fun rejectsMalformedBluetoothAddressesBeforeOpeningSocket() {
        var socketsCreated = 0

        listOf(
            "",
            "AA:BB:CC:DD:EE",
            "AA-BB-CC-DD-EE-FF",
            "AA:BB:CC:DD:EE:GG",
            "AABBCCDDEEFF00",
        ).forEach { address ->
            expectFailure<IllegalArgumentException> {
                GocSppTransport.connect(
                    bluetoothAddress = address,
                    service = GocRfcommService.IAP2,
                    connectAttempts = 1,
                    retryDelayMillis = 0,
                    socketFactory = {
                        socketsCreated++
                        FakeGocSppSocket()
                    },
                    sleeper = {},
                )
            }
        }

        assertEquals(0, socketsCreated)
    }

    @Test
    fun writesAndFlushesAddressHandshakeBeforeFirstPayload() {
        val socket = FakeGocSppSocket(inputBytes = byteArrayOf(0x11, 0x22, 0x33))
        val transport = connect(socket, "aa:bb:cc:dd:ee:ff")

        assertEquals(GocSppTransport.SOCKET_NAME, socket.connectedSocketName)
        assertSame(socket.inputStream, transport.inputStream)
        assertSame(socket.outputStream, transport.outputStream)
        assertEquals("AABBCCDDEEFF", transport.remoteAddress)
        assertEquals(GocRfcommService.IAP2, transport.service)
        assertEquals(1, socket.recordingOutput.flushCount)
        assertEquals(1, socket.recordingOutput.writes.size)
        assertArrayEquals(
            byteArrayOf(1) + "AABBCCDDEEFF".toByteArray(Charsets.US_ASCII),
            socket.recordingOutput.writes.single(),
        )

        val marker = byteArrayOf(
            0xff.toByte(),
            0x55,
            0x02,
            0x00,
            0xee.toByte(),
            0x10,
        )
        transport.send(marker)

        assertEquals(2, socket.recordingOutput.flushCount)
        assertEquals(2, socket.recordingOutput.writes.size)
        assertArrayEquals(marker, socket.recordingOutput.writes[1])
        assertArrayEquals(byteArrayOf(0x11, 0x22), transport.recv(2, 50))
        assertEquals(50, socket.readTimeoutMillis)
    }

    @Test
    fun writesSerialPortSelectorOnlyInsideAddressHandshake() {
        val socket = FakeGocSppSocket()
        val transport = GocSppTransport.connect(
            bluetoothAddress = "AA:BB:CC:DD:EE:FF",
            service = GocRfcommService.SERIAL_PORT,
            connectAttempts = 1,
            retryDelayMillis = 0,
            socketFactory = { socket },
            sleeper = {},
        )

        val handshake = socket.recordingOutput.writes.single()
        assertEquals(13, handshake.size)
        assertEquals(2, handshake[0].toInt())
        assertArrayEquals(
            "AABBCCDDEEFF".toByteArray(Charsets.US_ASCII),
            handshake.copyOfRange(1, handshake.size),
        )

        val payload = byteArrayOf(0x01, 0x02, 0x03)
        transport.send(payload)
        assertArrayEquals(payload, socket.recordingOutput.writes[1])
        assertEquals(GocRfcommService.SERIAL_PORT, transport.service)
    }

    @Test
    fun retriesOnlyFailuresBeforeSocketConnection() {
        val unavailable = FakeGocSppSocket(
            connectFailure = IOException("connect failed: ENOENT (No such file or directory)"),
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
        assertEquals(1, connected.recordingOutput.writes.size)
        transport.close()
    }

    @Test
    fun doesNotRetryPermissionFailure() {
        val denied = FakeGocSppSocket(connectFailure = IOException("connect failed: EACCES"))
        val unused = FakeGocSppSocket()
        val sockets = ArrayDeque(listOf(denied, unused))

        expectFailure<IOException> {
            GocSppTransport.connect(
                bluetoothAddress = "AABBCCDDEEFF",
                service = GocRfcommService.IAP2,
                connectAttempts = 2,
                retryDelayMillis = 25,
                socketFactory = { sockets.removeFirst() },
                sleeper = { fail("Permission failure must not be retried") },
            )
        }

        assertEquals(1, denied.closeCount)
        assertEquals(0, unused.connectCount)
        assertEquals(1, sockets.size)
    }

    @Test
    fun doesNotRetryAfterHandshakeWriteStarts() {
        val handshakeFailure = IOException("handshake failed")
        val first = FakeGocSppSocket(outputFailure = handshakeFailure)
        val unused = FakeGocSppSocket()
        val sockets = ArrayDeque(listOf(first, unused))

        val thrown = expectFailure<IOException> {
            GocSppTransport.connect(
                bluetoothAddress = "AABBCCDDEEFF",
                service = GocRfcommService.IAP2,
                connectAttempts = 2,
                retryDelayMillis = 0,
                socketFactory = { sockets.removeFirst() },
                sleeper = {},
            )
        }

        assertSame(handshakeFailure, thrown)
        assertEquals(1, first.closeCount)
        assertEquals(0, unused.connectCount)
        assertEquals(1, sockets.size)
    }

    @Test
    fun readTimeoutSurfacedAsPlainIoExceptionReturnsNullAndKeepsSocketOpen() {
        val messages = ArrayDeque(
            listOf(
                IoResult.Failure(IOException("read failed: EAGAIN (Try again)")),
                IoResult.Failure(IOException("recvfrom failed: EWOULDBLOCK (Resource temporarily unavailable)")),
                IoResult.Bytes(byteArrayOf(0x41, 0x42)),
            ),
        )
        val stream = ScriptedInputStream(messages)
        val socket = FakeGocSppSocket(inputStreamOverride = stream)
        val transport = connect(socket, "AABBCCDDEEFF")

        assertNull(transport.recv(8, 100))
        assertNull(transport.recv(8, 100))
        assertArrayEquals(byteArrayOf(0x41, 0x42), transport.recv(8, 100))
        assertEquals(0, socket.closeCount)

        transport.close()
        assertEquals(1, socket.closeCount)
    }

    @Test
    fun readTimeoutTreatsSocketTimeoutExceptionCauseAsNoData() {
        val cause = java.net.SocketTimeoutException("wrapped")
        val stream = ScriptedInputStream(
            ArrayDeque(listOf(IoResult.Failure(IOException("wrapped", cause)))),
        )
        val socket = FakeGocSppSocket(inputStreamOverride = stream)
        val transport = connect(socket, "AABBCCDDEEFF")

        assertNull(transport.recv(4, 50))
        assertEquals(0, socket.closeCount)
    }

    @Test
    fun genuineReadFailuresRemainTerminal() {
        val stream = ScriptedInputStream(
            ArrayDeque(listOf(IoResult.Failure(IOException("Connection reset by peer")))),
        )
        val socket = FakeGocSppSocket(inputStreamOverride = stream)
        val transport = connect(socket, "AABBCCDDEEFF")

        val thrown = expectFailure<IOException> { transport.recv(4, 50) }
        assertTrue(thrown.message!!.contains("Connection reset"))
        assertEquals(1, socket.closeCount)
    }

    @Test
    fun closeIsIdempotentAndClosedStreamRejectsWrites() {
        val socket = FakeGocSppSocket()
        val transport = connect(socket, "AABBCCDDEEFF")

        transport.close()
        transport.close()

        assertEquals(1, socket.closeCount)
        assertTrue(transport.recv(16, 0)!!.isEmpty())
        expectFailure<IOException> {
            transport.send(byteArrayOf(1))
        }
    }

    private fun connect(socket: FakeGocSppSocket, address: String): GocSppTransport =
        GocSppTransport.connect(
            bluetoothAddress = address,
            service = GocRfcommService.IAP2,
            connectAttempts = 1,
            retryDelayMillis = 0,
            socketFactory = { socket },
            sleeper = {},
        )

    private inline fun <reified T : Throwable> expectFailure(block: () -> Unit): T {
        try {
            block()
            fail("Expected ${T::class.java.simpleName}")
        } catch (failure: Throwable) {
            if (failure is T) return failure
            throw failure
        }
        error("unreachable")
    }

    private class FakeGocSppSocket(
        inputBytes: ByteArray = ByteArray(0),
        inputStreamOverride: InputStream? = null,
        private val connectFailure: IOException? = null,
        outputFailure: IOException? = null,
    ) : GocSppSocket {
        override val inputStream: InputStream = inputStreamOverride ?: ByteArrayInputStream(inputBytes)
        val recordingOutput = RecordingOutputStream(outputFailure)
        override val outputStream: OutputStream = recordingOutput

        var connectedSocketName: String? = null
        var connectCount = 0
        var closeCount = 0
        var readTimeoutMillis = -1

        override fun connectReserved(socketName: String) {
            connectCount++
            connectedSocketName = socketName
            connectFailure?.let { throw it }
        }

        override fun setReadTimeout(timeoutMillis: Int) {
            readTimeoutMillis = timeoutMillis
        }

        override fun close() {
            closeCount++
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
            flushCount++
        }
    }

    private sealed class IoResult {
        class Bytes(val payload: ByteArray) : IoResult()
        class Failure(val failure: IOException) : IoResult()
        object EndOfStream : IoResult()
    }

    private class ScriptedInputStream(
        private val script: ArrayDeque<IoResult>,
    ) : InputStream() {
        override fun read(): Int = throw UnsupportedOperationException("byte-at-a-time read is not used")

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val next = script.removeFirstOrNull() ?: return -1
            return when (next) {
                is IoResult.Bytes -> {
                    val count = kotlin.math.min(length, next.payload.size)
                    System.arraycopy(next.payload, 0, buffer, offset, count)
                    if (count < next.payload.size) {
                        script.addFirst(IoResult.Bytes(next.payload.copyOfRange(count, next.payload.size)))
                    }
                    count
                }
                is IoResult.Failure -> throw next.failure
                IoResult.EndOfStream -> -1
            }
        }

        override fun available(): Int {
            val head = script.firstOrNull() ?: return 0
            return if (head is IoResult.Bytes) head.payload.size else 0
        }
    }
}
