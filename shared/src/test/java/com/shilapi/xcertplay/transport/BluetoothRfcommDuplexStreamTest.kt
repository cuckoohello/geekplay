package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.network.connectRfcommSocket
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothRfcommDuplexStreamTest {
    @Test
    fun receivesBufferedBytesInRequestedChunksAndThenEof() {
        val socket = FakeSocket(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)))
        val stream = BluetoothRfcommDuplexStream(socket)

        assertArrayEquals(byteArrayOf(1, 2), stream.recv(2, 1_000))
        assertArrayEquals(byteArrayOf(3, 4, 5), stream.recv(8, 1_000))
        assertArrayEquals(byteArrayOf(), stream.recv(8, 1_000))
        stream.close()

        assertEquals(1, socket.closeCount)
    }

    @Test
    fun sendWritesAndFlushesSocketOutput() {
        val socket = FakeSocket(BlockingInputStream())
        val stream = BluetoothRfcommDuplexStream(socket)

        stream.send(byteArrayOf(0x40, 0x40, 0x01))
        stream.close()

        assertArrayEquals(byteArrayOf(0x40, 0x40, 0x01), socket.output.toByteArray())
        assertEquals(1, socket.flushCount)
    }

    @Test
    fun receiveTimeoutReturnsNullWithoutClosingStream() {
        val input = BlockingInputStream()
        val socket = FakeSocket(input)
        val stream = BluetoothRfcommDuplexStream(socket)

        assertNull(stream.recv(32, 20))
        stream.close()

        assertEquals(1, socket.closeCount)
    }

    @Test
    fun closeUnblocksAWaitingReceiveAndIsIdempotent() {
        val input = BlockingInputStream()
        val socket = FakeSocket(input)
        val stream = BluetoothRfcommDuplexStream(socket)
        val received = arrayOfNulls<ByteArray>(1)
        val complete = CountDownLatch(1)
        Thread {
            received[0] = stream.recv(32, 5_000)
            complete.countDown()
        }.start()

        assertTrue(input.readStarted.await(1, TimeUnit.SECONDS))
        stream.close()
        stream.close()

        assertTrue(complete.await(1, TimeUnit.SECONDS))
        assertArrayEquals(byteArrayOf(), received[0])
        assertEquals(1, socket.closeCount)
    }

    @Test
    fun readFailureIsReportedAndClosesSocket() {
        val expected = IOException("read failed")
        val socket = FakeSocket(
            object : InputStream() {
                override fun read(): Int = throw expected
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int = throw expected
            },
        )
        val stream = BluetoothRfcommDuplexStream(socket)

        val actual = assertThrows(IOException::class.java) {
            stream.recv(32, 1_000)
        }

        assertEquals("read failed", actual.message)
        assertTrue(socket.closed.await(1, TimeUnit.SECONDS))
        assertEquals(1, socket.closeCount)
    }

    @Test
    fun readerStopsAtTheSixtyFourKibibytePendingLimit() {
        val input = CountingInputStream(totalBytes = 100_000, expectedPauseBytes = 65_536)
        val stream = BluetoothRfcommDuplexStream(FakeSocket(input))

        assertTrue(input.expectedPauseReached.await(1, TimeUnit.SECONDS))
        Thread.sleep(20)
        assertEquals(65_536, input.bytesRead)

        stream.close()
    }

    @Test
    fun rfcommConnectReturnsAfterSuccessAndPropagatesFailure() {
        val success = FakeSocket(ByteArrayInputStream(byteArrayOf()))
        connectRfcommSocket(success, "AA:BB:CC:DD:EE:01", 1_000)
        assertEquals(1, success.connectCount)

        val failure = FakeSocket(
            ByteArrayInputStream(byteArrayOf()),
            connectAction = { throw IOException("refused") },
        )
        val actual = assertThrows(IOException::class.java) {
            connectRfcommSocket(failure, "AA:BB:CC:DD:EE:02", 1_000)
        }
        assertEquals("refused", actual.message)
    }

    @Test
    fun rfcommConnectTimeoutClosesSocket() {
        val release = CountDownLatch(1)
        val socket = FakeSocket(
            ByteArrayInputStream(byteArrayOf()),
            connectAction = { release.await() },
            closeAction = { release.countDown() },
        )

        val failure = assertThrows(IOException::class.java) {
            connectRfcommSocket(socket, "AA:BB:CC:DD:EE:01", 20)
        }

        assertTrue(failure.message.orEmpty().contains("Timed out after 20ms"))
        assertEquals(1, socket.closeCount)
    }

    private class FakeSocket(
        override val inputStream: InputStream,
        private val connectAction: () -> Unit = {},
        private val closeAction: () -> Unit = {},
    ) : BluetoothRfcommSocket {
        val output = ByteArrayOutputStream()
        var flushCount = 0
        var connectCount = 0
        var closeCount = 0
        val closed = CountDownLatch(1)

        override val outputStream: OutputStream = object : OutputStream() {
            override fun write(value: Int) {
                output.write(value)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                output.write(bytes, offset, length)
            }

            override fun flush() {
                flushCount += 1
            }
        }

        override fun connect() {
            connectCount += 1
            connectAction()
        }

        override fun close() {
            closeCount += 1
            try {
                closeAction()
                inputStream.close()
            } finally {
                closed.countDown()
            }
        }
    }

    private class BlockingInputStream : InputStream() {
        val readStarted = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun read(): Int {
            readStarted.countDown()
            release.await()
            return -1
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int = read()

        override fun close() {
            release.countDown()
        }
    }

    private class CountingInputStream(
        private val totalBytes: Int,
        private val expectedPauseBytes: Int,
    ) : InputStream() {
        val expectedPauseReached = CountDownLatch(1)
        @Volatile var bytesRead = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (bytesRead >= totalBytes) return -1
            val count = minOf(length, totalBytes - bytesRead)
            java.util.Arrays.fill(bytes, offset, offset + count, 0x5a.toByte())
            bytesRead += count
            if (bytesRead >= expectedPauseBytes) expectedPauseReached.countDown()
            return count
        }
    }
}
