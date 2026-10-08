package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CarLifeHotspotFrameCodecTest {
    @Test
    fun encodesMatchStatusFrame() {
        val payload = byteArrayOf(0x08, 0x01)
        val packet = CarLifeHotspotFrameCodec.encode(0x00010002, payload)

        assertEquals(10, packet.size)
        // length u16, reserved u16, service u32
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x02,
                0x00, 0x00,
                0x00, 0x01, 0x00, 0x02,
                0x08, 0x01,
            ),
            packet,
        )
    }

    @Test
    fun encodesEmptyPayload() {
        val packet = CarLifeHotspotFrameCodec.encode(0x00018009, ByteArray(0))
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x00,
                0x00, 0x00,
                0x00, 0x01, 0x80.toByte(), 0x09,
            ),
            packet,
        )
    }

    @Test
    fun decodeRoundTripsCommandFrame() {
        val payload = byteArrayOf(0x0a, 0x07, 0x41, 0x6e, 0x64, 0x72, 0x6f, 0x69, 0x64)
        val encoded = CarLifeHotspotFrameCodec.encode(0x00010004, payload)
        val decoded = CarLifeHotspotFrameCodec.decode(encoded)

        assertEquals(0x00010004, decoded.serviceType)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun encodeRejectsOverlongPayload() {
        val tooBig = ByteArray(0x10000)
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeHotspotFrameCodec.encode(1, tooBig)
        }
    }

    @Test
    fun decodeRejectsLengthMismatch() {
        val packet = byteArrayOf(
            0x00, 0x04,
            0x00, 0x00,
            0x00, 0x01, 0x00, 0x02,
            0x08, 0x01,
        )
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeHotspotFrameCodec.decode(packet)
        }
    }
}

class CarLifeHotspotStreamReaderTest {
    @Test
    fun readsAtomicFrame() {
        val stream = QueueStream(
            listOf(
                byteArrayOf(
                    0x00, 0x02,
                    0x00, 0x00,
                    0x00, 0x01, 0x00, 0x02,
                    0x08, 0x01,
                ),
            ),
        )
        val reader = CarLifeHotspotStreamReader(stream)

        val frame = reader.read(1_000)

        assertEquals(0x00010002, frame.serviceType)
        assertArrayEquals(byteArrayOf(0x08, 0x01), frame.payload)
    }

    @Test
    fun reassemblesHeaderSplitAcrossChunks() {
        val stream = QueueStream(
            listOf(
                byteArrayOf(0x00, 0x04, 0x00, 0x00),
                byteArrayOf(0x00, 0x01, 0x80.toByte(), 0x27),
                byteArrayOf(1, 2, 3, 4),
            ),
        )
        val reader = CarLifeHotspotStreamReader(stream)

        val frame = reader.read(1_000)

        assertEquals(0x00018027, frame.serviceType)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), frame.payload)
    }

    @Test
    fun timesOutWhenStreamStalls() {
        val stream = QueueStream(emptyList())
        val reader = CarLifeHotspotStreamReader(stream)

        assertThrows(SocketTimeoutException::class.java) {
            reader.read(5)
        }
    }

    @Test
    fun propagatesEofWhenStreamClosed() {
        val stream = QueueStream(listOf(ByteArray(0)))
        val reader = CarLifeHotspotStreamReader(stream)

        assertThrows(EOFException::class.java) {
            reader.read(1_000)
        }
    }

    private class QueueStream(chunks: List<ByteArray>) : BlockingDuplexByteStream {
        private val pending = ArrayDeque(chunks)
        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (pending.isEmpty()) return null
            val next = pending.removeFirst()
            if (next.size <= maxBytes) return next
            pending.addFirst(next.copyOfRange(maxBytes, next.size))
            return next.copyOf(maxBytes)
        }
        override fun close() = Unit
    }
}
