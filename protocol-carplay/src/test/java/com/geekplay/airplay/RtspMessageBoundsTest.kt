package com.geekplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RtspMessageBoundsTest {
    @Test
    fun headerAtLimitIsAccepted() {
        val parsed = RtspMessage.parseMessages(
            requestWithHeaderSize(RtspMessage.MAX_HEADER_BYTES),
        )

        assertEquals(1, parsed.messages.size)
    }

    @Test
    fun headerOverLimitIsRejected() {
        assertProtocolException(
            requestWithHeaderSize(RtspMessage.MAX_HEADER_BYTES + 1),
        )
    }

    @Test
    fun unterminatedHeaderOverLimitIsRejected() {
        val wire = ByteArray(RtspMessage.MAX_HEADER_BYTES + 1) { 'a'.code.toByte() }

        assertProtocolException(wire)
    }

    @Test
    fun bodyOverLimitIsRejectedFromContentLength() {
        assertProtocolException(
            requestWithHeaderLines("Content-Length: ${RtspMessage.MAX_BODY_BYTES + 1}"),
        )
    }

    @Test
    fun bodyAtLimitIsAccepted() {
        val body = ByteArray(RtspMessage.MAX_BODY_BYTES)

        val parsed = RtspMessage.parseMessages(request(body))

        assertEquals(RtspMessage.MAX_BODY_BYTES, parsed.messages.single().body.size)
    }

    @Test
    fun emptyContentLengthIsRejected() {
        assertProtocolException(requestWithHeaderLines("Content-Length: "))
    }

    @Test
    fun negativeContentLengthIsRejected() {
        assertProtocolException(requestWithHeaderLines("Content-Length: -1"))
    }

    @Test
    fun nonNumericContentLengthIsRejected() {
        assertProtocolException(requestWithHeaderLines("Content-Length: 12x"))
    }

    @Test
    fun overflowingContentLengthIsRejected() {
        assertProtocolException(
            requestWithHeaderLines("Content-Length: 9223372036854775808"),
        )
    }

    @Test
    fun conflictingContentLengthsAreRejected() {
        assertProtocolException(
            requestWithHeaderLines(
                "Content-Length: 4",
                "Content-Length: 5",
            ),
        )
    }

    @Test
    fun duplicateEqualContentLengthIsAccepted() {
        val body = byteArrayOf(1, 2, 3)
        val wire =
            requestWithHeaderLines(
                "Content-Length: 3",
                "content-length: 3",
            ) + body

        val parsed = RtspMessage.parseMessages(wire)

        assertArrayEquals(body, parsed.messages.single().body)
    }

    @Test
    fun fragmentedMessageStillParses() {
        val body = ByteArray(4_096) { (it * 31).toByte() }
        val wire = request(body)
        val accumulated = ByteAccumulator(16, 32 * 1024)
        var parsedMessage: RtspMessage.Request? = null
        var offset = 0

        while (offset < wire.size) {
            val count = minOf(37, wire.size - offset)
            accumulated.append(wire, offset, count)
            offset += count
            val parsed = RtspMessage.parseMessages(
                accumulated.bytes,
                accumulated.offset,
                accumulated.size,
            )
            if (parsed.messages.isNotEmpty()) parsedMessage = parsed.messages.single()
            accumulated.consume(parsed.consumedBytes)
        }

        assertArrayEquals(body, parsedMessage!!.body)
        assertEquals(0, accumulated.size)
    }

    private fun assertProtocolException(wire: ByteArray) {
        assertThrows(RtspProtocolException::class.java) {
            RtspMessage.parseMessages(wire)
        }
    }

    private fun request(body: ByteArray): ByteArray =
        requestWithHeaderLines(
            "CSeq: 1",
            "Content-Length: ${body.size}",
        ) + body

    private fun requestWithHeaderLines(vararg headerLines: String): ByteArray =
        buildString {
            append("POST /command RTSP/1.0\r\n")
            headerLines.forEach { append(it).append("\r\n") }
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)

    private fun requestWithHeaderSize(headerBytes: Int): ByteArray {
        val prefix = "POST /command RTSP/1.0\r\nX-Pad: "
        val suffix = "\r\nContent-Length: 0"
        val padding = headerBytes - prefix.length - suffix.length
        require(padding >= 0)
        val header = prefix + "a".repeat(padding) + suffix
        check(header.length == headerBytes)
        return (header + "\r\n\r\n").toByteArray(Charsets.US_ASCII)
    }
}
