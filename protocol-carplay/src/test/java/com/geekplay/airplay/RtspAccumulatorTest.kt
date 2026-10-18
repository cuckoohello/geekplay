package com.geekplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RtspAccumulatorTest {
    @Test
    fun fragmentedMessageConsumesOnlyAfterTheBodyIsComplete() {
        val body = ByteArray(64_000) { (it * 17).toByte() }
        val wire = request(1, body)
        val accumulated = ByteAccumulator(32, 128 * 1024)
        var parsedMessages = emptyList<RtspMessage.Request>()

        wire.indices.forEach { index ->
            accumulated.append(wire, index, 1)
            val parsed = RtspMessage.parseMessages(
                accumulated.bytes,
                accumulated.offset,
                accumulated.size,
            )
            if (parsed.messages.isNotEmpty()) parsedMessages = parsed.messages
            accumulated.consume(parsed.consumedBytes)
        }

        assertEquals(1, parsedMessages.size)
        assertArrayEquals(body, parsedMessages.single().body)
        assertEquals(0, accumulated.size)
    }

    @Test
    fun parsesMultipleMessagesAndReportsConsumedWindowBytes() {
        val first = request(1, byteArrayOf(1, 2))
        val second = request(2, byteArrayOf(3))
        val prefix = byteArrayOf(99, 98, 97)
        val source = prefix + first + second + byteArrayOf(42)

        val parsed = RtspMessage.parseMessages(
            source,
            offset = prefix.size,
            length = first.size + second.size,
        )

        assertEquals(listOf("1", "2"), parsed.messages.map { it.headers["cseq"] })
        assertEquals(first.size + second.size, parsed.consumedBytes)
    }

    @Test
    fun partialBodyIsRetainedWithoutRestCopy() {
        val complete = request(3, byteArrayOf(1, 2, 3, 4))
        val partial = complete.copyOf(complete.size - 1)

        val parsed = RtspMessage.parseMessages(partial, 0, partial.size)

        assertTrue(parsed.messages.isEmpty())
        assertEquals(0, parsed.consumedBytes)
    }

    @Test
    fun accumulatorCompactsGrowsAndEnforcesItsBound() {
        val accumulated = ByteAccumulator(4, 16)
        accumulated.append(byteArrayOf(1, 2, 3, 4), 0, 4)
        accumulated.consume(3)
        accumulated.append(byteArrayOf(5, 6, 7, 8), 0, 4)

        assertArrayEquals(
            byteArrayOf(4, 5, 6, 7, 8),
            accumulated.bytes.copyOfRange(
                accumulated.offset,
                accumulated.offset + accumulated.size,
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            accumulated.append(ByteArray(12), 0, 12)
        }
    }

    private fun request(cseq: Int, body: ByteArray): ByteArray =
        (
            "POST /command RTSP/1.0\r\n" +
                "CSeq: $cseq\r\n" +
                "Content-Length: ${body.size}\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII) + body
}
