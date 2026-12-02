package com.geekplay.protocol.carlife

import com.geekplay.transport.BlockingDuplexByteStream
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeFrameCodecTest {
    @Test
    fun dataChannelUsesTheEightByteControlHeader() {
        val frame = CarLifeFrame(CarLifeChannel.RESERVED, 0x00078001, byteArrayOf(8, 1))
        assertArrayEquals(hex("000000070000000a00020000000780010801"), CarLifeFrameCodec.encode(frame))
        assertFrameEquals(frame, CarLifeFrameCodec.decode(CarLifeFrameCodec.encode(frame)))
    }

    @Test
    fun protocolVersionFrameMatchesKnownCarLifeWireBytes() {
        val packet = CarLifeFrameCodec.encode(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.HU_PROTOCOL_VERSION,
                payload = CarLifeProtoCodec.encode(CarLifeProtocolVersion(4, 0)),
            ),
        )

        assertArrayEquals(
            hex(
                "00000001" +
                    "0000000c" +
                    "00040000" +
                    "00018001" +
                    "08041000",
            ),
            packet,
        )
        assertFrameEquals(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.HU_PROTOCOL_VERSION,
                payload = hex("08041000"),
            ),
            CarLifeFrameCodec.decode(packet),
        )
    }

    @Test
    fun mediaFrameUsesTwelveByteInnerHeader() {
        val packet = CarLifeFrameCodec.encode(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = byteArrayOf(1, 2),
                timestamp = 0x01020304,
            ),
        )

        assertArrayEquals(
            hex(
                "00000002" +
                    "0000000e" +
                    "00000002" +
                    "01020304" +
                    "00020001" +
                    "0102",
            ),
            packet,
        )
        assertFrameEquals(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = byteArrayOf(1, 2),
                timestamp = 0x01020304,
            ),
            CarLifeFrameCodec.decode(packet),
        )
    }

    @Test
    fun channelBodyOmitsUsbOuterHeader() {
        val body = CarLifeFrameCodec.encodeBody(
            CarLifeFrame(
                channel = CarLifeChannel.TOUCH,
                serviceType = CarLifeService.TOUCH_HARD_KEY,
                payload = hex("0810"),
            ),
        )

        assertArrayEquals(hex("00020000000680080810"), body)
    }

    @Test
    fun splitBodyDecoderTakesOwnershipOfPayloadWithoutCopying() {
        val payload = hex("000000016501")
        val frame = CarLifeFrameCodec.decodeBodyParts(
            channel = CarLifeChannel.VIDEO,
            header = hex("000000060102030400020001"),
            payload = payload,
        )

        assertSame(payload, frame.payload)
        assertEquals(CarLifeService.VIDEO_DATA, frame.serviceType)
        assertEquals(0x01020304, frame.timestamp)
    }

    @Test
    fun channelReaderReassemblesLongHeaderAndPayload() {
        val body = CarLifeFrameCodec.encodeBody(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = hex("000000016501"),
                timestamp = 1234,
            ),
        )
        val stream = FakeStream(
            body.copyOfRange(0, 5),
            body.copyOfRange(5, 13),
            body.copyOfRange(13, body.size),
        )

        val frame = CarLifeChannelStreamReader(stream, CarLifeChannel.VIDEO).read(1_000)

        assertEquals(CarLifeService.VIDEO_DATA, frame.serviceType)
        assertEquals(1234, frame.timestamp)
        assertArrayEquals(hex("000000016501"), frame.payload)
    }

    @Test
    fun channelReaderResumesPartialHeaderAfterTimeout() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
            payload = hex("0801"),
        )
        val body = CarLifeFrameCodec.encodeBody(expected)
        val stream = ScriptedStream(
            body.copyOfRange(0, 4),
            null,
            body.copyOfRange(4, body.size),
        )
        val reader = CarLifeChannelStreamReader(stream, CarLifeChannel.COMMAND)

        assertThrows(SocketTimeoutException::class.java) { reader.read(1_000) }

        assertFrameEquals(expected, reader.read(1_000))
    }

    @Test
    fun channelReaderResumesPartialPayloadAfterTimeout() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = hex("000000016501"),
            timestamp = 1234,
        )
        val body = CarLifeFrameCodec.encodeBody(expected)
        val stream = ScriptedStream(
            body.copyOfRange(0, CarLifeFrameCodec.LONG_HEADER_BYTES + 2),
            null,
            body.copyOfRange(CarLifeFrameCodec.LONG_HEADER_BYTES + 2, body.size),
        )
        val reader = CarLifeChannelStreamReader(stream, CarLifeChannel.VIDEO)

        assertThrows(SocketTimeoutException::class.java) { reader.read(1_000) }

        assertFrameEquals(expected, reader.read(1_000))
    }

    @Test
    fun readerHandlesFragmentedAndCoalescedUsbReads() {
        val first = CarLifeFrameCodec.encode(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
                payload = hex("0801"),
            ),
        )
        val second = CarLifeFrameCodec.encode(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_HEARTBEAT,
                timestamp = 1234,
            ),
        )
        val combined = first + second
        val stream = FakeStream(
            combined.copyOfRange(0, 3),
            combined.copyOfRange(3, 11),
            combined.copyOfRange(11, combined.size),
        )
        val reader = CarLifeFrameReader(stream)

        assertEquals(
            CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
            reader.read(1_000).serviceType,
        )
        val heartbeat = reader.read(1_000)
        assertEquals(CarLifeChannel.VIDEO, heartbeat.channel)
        assertEquals(CarLifeService.VIDEO_HEARTBEAT, heartbeat.serviceType)
        assertEquals(1234, heartbeat.timestamp)
    }

    @Test
    fun framedReaderResumesPartialOuterHeaderAfterTimeout() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
            payload = hex("0801"),
        )
        val packet = CarLifeFrameCodec.encode(expected)
        val stream = ScriptedStream(
            packet.copyOfRange(0, 4),
            null,
            packet.copyOfRange(4, packet.size),
        )
        val reader = CarLifeFrameReader(stream)

        assertThrows(SocketTimeoutException::class.java) { reader.read(1_000) }

        assertFrameEquals(expected, reader.read(1_000))
    }

    @Test
    fun framedReaderResumesPartialInnerHeaderAfterTimeout() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = hex("000000016501"),
            timestamp = 1234,
        )
        val packet = CarLifeFrameCodec.encode(expected)
        val splitAt = 8 + 5
        val stream = ScriptedStream(
            packet.copyOfRange(0, splitAt),
            null,
            packet.copyOfRange(splitAt, packet.size),
        )
        val reader = CarLifeFrameReader(stream)

        assertThrows(SocketTimeoutException::class.java) { reader.read(1_000) }

        assertFrameEquals(expected, reader.read(1_000))
    }

    @Test
    fun framedReaderResumesPartialPayloadAfterTimeout() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = hex("000000016501"),
            timestamp = 1234,
        )
        val packet = CarLifeFrameCodec.encode(expected)
        val splitAt = 8 + CarLifeFrameCodec.LONG_HEADER_BYTES + 2
        val stream = ScriptedStream(
            packet.copyOfRange(0, splitAt),
            null,
            packet.copyOfRange(splitAt, packet.size),
        )
        val reader = CarLifeFrameReader(stream)

        assertThrows(SocketTimeoutException::class.java) { reader.read(1_000) }

        assertFrameEquals(expected, reader.read(1_000))
    }

    @Test
    fun framedReaderReusesFixedHeaderBuffersAcrossFrames() {
        val command = CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
        )
        val video = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_HEARTBEAT,
        )
        val stream = DirectStream(
            CarLifeFrameCodec.encode(command) +
                CarLifeFrameCodec.encode(command) +
                CarLifeFrameCodec.encode(video) +
                CarLifeFrameCodec.encode(video),
        )
        val reader = CarLifeFrameReader(stream)

        repeat(4) { reader.read(1_000) }

        assertEquals(8, stream.targets.size)
        assertSame(stream.targets[0], stream.targets[2])
        assertSame(stream.targets[0], stream.targets[4])
        assertSame(stream.targets[0], stream.targets[6])
        assertSame(stream.targets[1], stream.targets[3])
        assertSame(stream.targets[5], stream.targets[7])
    }

    @Test
    fun readersRequestDataDirectlyIntoFrameBuffers() {
        val expected = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = hex("000000016501"),
            timestamp = 1234,
        )
        val framedStream = DirectStream(CarLifeFrameCodec.encode(expected))
        val channelStream = DirectStream(CarLifeFrameCodec.encodeBody(expected))

        assertFrameEquals(expected, CarLifeFrameReader(framedStream).read(1_000))
        assertFrameEquals(
            expected,
            CarLifeChannelStreamReader(channelStream, CarLifeChannel.VIDEO).read(1_000),
        )
        assertTrue(framedStream.directReads > 0)
        assertTrue(channelStream.directReads > 0)
    }

    @Test
    fun oversizedOuterBodyIsRejectedBeforeAllocation() {
        val stream = FakeStream(
            hex("0000000104000001"),
        )

        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeFrameReader(stream).read(1_000)
        }
    }

    private fun assertFrameEquals(expected: CarLifeFrame, actual: CarLifeFrame) {
        assertEquals(expected.channel, actual.channel)
        assertEquals(expected.serviceType, actual.serviceType)
        assertEquals(expected.timestamp, actual.timestamp)
        assertEquals(expected.reserved, actual.reserved)
        assertArrayEquals(expected.payload, actual.payload)
    }

    private class FakeStream(vararg chunks: ByteArray) : BlockingDuplexByteStream {
        private val chunks = ArrayDeque(chunks.toList())

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val next = chunks.pollFirst() ?: return null
            if (next.size <= maxBytes) return next
            chunks.addFirst(next.copyOfRange(maxBytes, next.size))
            return next.copyOf(maxBytes)
        }

        override fun close() = Unit
    }

    private class DirectStream(
        private val bytes: ByteArray,
    ) : BlockingDuplexByteStream {
        private var cursor = 0
        val targets = mutableListOf<ByteArray>()
        var directReads = 0
            private set

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
            throw AssertionError("Reader allocated through recv() instead of using recvInto()")

        override fun recvInto(
            target: ByteArray,
            offset: Int,
            maxBytes: Int,
            timeoutMillis: Long,
        ): Int {
            if (cursor == bytes.size) return 0
            targets += target
            val count = minOf(maxBytes, bytes.size - cursor)
            bytes.copyInto(target, offset, cursor, cursor + count)
            cursor += count
            directReads++
            return count
        }

        override fun close() = Unit
    }

    private class ScriptedStream(vararg responses: ByteArray?) : BlockingDuplexByteStream {
        private val responses = responses.toMutableList()

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (responses.isEmpty()) return null
            val next = responses.removeAt(0) ?: return null
            if (next.size <= maxBytes) return next
            responses.add(0, next.copyOfRange(maxBytes, next.size))
            return next.copyOf(maxBytes)
        }

        override fun close() = Unit
    }

    companion object {
        private fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
