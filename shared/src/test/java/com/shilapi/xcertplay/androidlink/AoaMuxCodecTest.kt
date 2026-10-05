package com.shilapi.xcertplay.androidlink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AoaMuxCodecTest {
    @Test
    fun encodesBigEndianHeaderAndPadsShortPayload() {
        val encoded = AoaMuxCodec.encode(AoaMuxFrame(7, byteArrayOf(1, 2, 3)))

        assertEquals(16, encoded.size)
        assertEquals(7, ByteBuffer.wrap(encoded, 0, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertEquals(3, ByteBuffer.wrap(encoded, 4, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(byteArrayOf(1, 2, 3), encoded.copyOfRange(8, 11))
        assertArrayEquals(ByteArray(5), encoded.copyOfRange(11, 16))
    }

    @Test
    fun roundTripsCreateSocketMessage() {
        val message = AoaCreateSocket(
            port = AoaSocketMultiplexer.AUTH_PORT,
            channelId = -1,
            socketType = 1,
            messageType = 1,
        )
        val encoded = AoaMuxCodec.encodeCreateSocket(message)
        val (channelId, payloadSize) = AoaMuxCodec.decodeHeader(encoded.copyOfRange(0, 8))

        assertEquals(AoaMuxCodec.CREATE_SOCKET_CHANNEL_ID, channelId)
        assertEquals(AoaMuxCodec.CREATE_SOCKET_BODY_SIZE, payloadSize)
        assertEquals(message, AoaMuxCodec.decodeCreateSocket(encoded.copyOfRange(8, 18)))
    }

    @Test
    fun rejectsPayloadAboveBoundedTransportLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            AoaMuxCodec.encode(
                AoaMuxFrame(
                    channelId = 2,
                    payload = ByteArray(AoaMuxCodec.MAXIMUM_PAYLOAD_SIZE + 1),
                ),
            )
        }
    }
}
