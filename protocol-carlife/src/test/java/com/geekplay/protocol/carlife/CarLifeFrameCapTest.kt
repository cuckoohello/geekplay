package com.geekplay.protocol.carlife

import com.geekplay.transport.BlockingDuplexByteStream
import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CarLifeFrameCapTest {
    @Test
    fun channelCapsDistinguishCommandVideoAndAudio() {
        assertEquals(
            CarLifeFrameCodec.MAX_SHORT_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.COMMAND),
        )
        assertEquals(
            CarLifeFrameCodec.MAX_SHORT_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.TOUCH),
        )
        assertEquals(
            CarLifeFrameCodec.MAX_VIDEO_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.VIDEO),
        )
        assertEquals(
            CarLifeFrameCodec.MAX_AUDIO_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.MEDIA),
        )
        assertEquals(
            CarLifeFrameCodec.MAX_AUDIO_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.TTS),
        )
        assertEquals(
            CarLifeFrameCodec.MAX_AUDIO_BODY_BYTES,
            CarLifeFrameCodec.maxBodyBytes(CarLifeChannel.VOICE_RECOGNITION),
        )
    }

    @Test
    fun encodeRejectsPayloadsAboveTheChannelCap() {
        CarLifeFrameCodec.encodeBody(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = ByteArray(CarLifeFrameCodec.maxPayloadBytes(CarLifeChannel.VIDEO)),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeFrameCodec.encodeBody(
                CarLifeFrame(
                    channel = CarLifeChannel.VIDEO,
                    serviceType = CarLifeService.VIDEO_DATA,
                    payload = ByteArray(
                        CarLifeFrameCodec.maxPayloadBytes(CarLifeChannel.VIDEO) + 1,
                    ),
                ),
            )
        }

        CarLifeFrameCodec.encodeBody(
            CarLifeFrame(
                channel = CarLifeChannel.MEDIA,
                serviceType = CarLifeService.MEDIA_DATA,
                payload = ByteArray(CarLifeFrameCodec.maxPayloadBytes(CarLifeChannel.MEDIA)),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeFrameCodec.encodeBody(
                CarLifeFrame(
                    channel = CarLifeChannel.MEDIA,
                    serviceType = CarLifeService.MEDIA_DATA,
                    payload = ByteArray(
                        CarLifeFrameCodec.maxPayloadBytes(CarLifeChannel.MEDIA) + 1,
                    ),
                ),
            )
        }
    }

    @Test
    fun channelReaderRejectsOversizedVideoBeforeAllocatingPayload() {
        val header = mediaHeader(
            payloadBytes = CarLifeFrameCodec.MAX_VIDEO_BODY_BYTES,
            serviceType = CarLifeService.VIDEO_DATA,
        )
        val stream = HeaderOnlyStream(header)
        val reader = CarLifeChannelStreamReader(stream, CarLifeChannel.VIDEO)

        assertThrows(CarLifeProtocolException::class.java) {
            reader.read(1_000)
        }
        assertEquals(1, stream.reads)
    }

    @Test
    fun outerFrameReaderRejectsOversizedBodyBeforeReadingInnerHeader() {
        val outer = ByteArray(8)
        writeInt32(outer, 0, CarLifeChannel.VIDEO)
        writeInt32(outer, 4, CarLifeFrameCodec.MAX_VIDEO_BODY_BYTES + 1)
        val stream = HeaderOnlyStream(outer)
        val reader = CarLifeFrameReader(stream)

        assertThrows(CarLifeProtocolException::class.java) {
            reader.read(1_000)
        }
        assertEquals(1, stream.reads)
    }

    @Test
    fun decodeRejectsOversizedBodyLengthBeforeCopying() {
        val packet = ByteArray(8)
        writeInt32(packet, 0, CarLifeChannel.VIDEO)
        writeInt32(packet, 4, CarLifeFrameCodec.MAX_VIDEO_BODY_BYTES + 1)

        assertThrows(IllegalArgumentException::class.java) {
            CarLifeFrameCodec.decode(packet)
        }
    }

    private class HeaderOnlyStream(
        private val header: ByteArray,
    ) : BlockingDuplexByteStream {
        private val queued = ArrayDeque<ByteArray>().apply { addLast(header.copyOf()) }
        var reads = 0
            private set

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val target = ByteArray(maxBytes)
            val count = recvInto(target, 0, maxBytes, timeoutMillis) ?: return null
            return target.copyOf(count)
        }

        override fun recvInto(
            target: ByteArray,
            offset: Int,
            maxBytes: Int,
            timeoutMillis: Long,
        ): Int? {
            reads++
            val next = queued.pollFirst() ?: error("reader requested payload bytes")
            val count = minOf(maxBytes, next.size)
            next.copyInto(target, offset, 0, count)
            if (count < next.size) {
                queued.addFirst(next.copyOfRange(count, next.size))
            }
            return count
        }

        override fun close() = Unit
    }

    private companion object {
        fun mediaHeader(payloadBytes: Int, serviceType: Int): ByteArray =
            ByteArray(12).also { header ->
                writeInt32(header, 0, payloadBytes)
                writeInt32(header, 8, serviceType)
            }

        fun writeInt32(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value ushr 24).toByte()
            target[offset + 1] = (value ushr 16).toByte()
            target[offset + 2] = (value ushr 8).toByte()
            target[offset + 3] = value.toByte()
        }
    }
}
