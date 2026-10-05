package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class UCarProtocolTest {
    @Test
    fun crcMatchesArcReferenceVector() {
        assertEquals(
            0xbb3d,
            UCarProtocolCodec.crc16("123456789".toByteArray(Charsets.US_ASCII)),
        )
    }

    @Test
    fun frameRoundTripsAllHeaderFields() {
        val original = UCarMessage(
            sequenceId = 42,
            sourceIsPhone = false,
            dataFormat = UCarDataFormat.PROTOBUF,
            messageType = UCarMessageType.RESPONSE,
            category = UCarCategory.AUTH,
            method = 2,
            body = byteArrayOf(1, 2, 3, 4),
            timestampSeconds = 123,
        )

        val decoded = UCarProtocolCodec.read(
            ByteArrayInputStream(UCarProtocolCodec.encode(original)),
        )

        assertEquals(original.sequenceId, decoded.sequenceId)
        assertFalse(decoded.sourceIsPhone)
        assertEquals(original.dataFormat, decoded.dataFormat)
        assertEquals(original.messageType, decoded.messageType)
        assertEquals(original.category, decoded.category)
        assertEquals(original.method, decoded.method)
        assertEquals(original.timestampSeconds, decoded.timestampSeconds)
        assertArrayEquals(original.body, decoded.body)
    }

    @Test
    fun encryptedFrameRoundTrips() {
        val key = ByteArray(16) { it.toByte() }
        val original = UCarMessage(
            sequenceId = 7,
            sourceIsPhone = false,
            dataFormat = UCarDataFormat.PROTOBUF,
            messageType = UCarMessageType.SEND,
            category = UCarCategory.CERTIFICATE,
            method = 1,
            body = "certificate".toByteArray(),
            timestampSeconds = 456,
        )

        val encoded = UCarProtocolCodec.encode(original, key)
        val decoded = UCarProtocolCodec.read(ByteArrayInputStream(encoded), key)

        assertArrayEquals(original.body, decoded.body)
        assertEquals(original.category, decoded.category)
    }

    @Test
    fun readerRejectsChannelSpecificSizeLimitBeforeAllocatingBody() {
        val encoded = UCarProtocolCodec.encode(
            UCarMessage(
                sequenceId = 9,
                sourceIsPhone = true,
                dataFormat = UCarDataFormat.PROTOBUF,
                messageType = UCarMessageType.REQUEST,
                category = UCarCategory.AUTH,
                method = 1,
                body = ByteArray(128),
            ),
        )

        assertThrows(IOException::class.java) {
            UCarProtocolCodec.read(
                ByteArrayInputStream(encoded),
                maximumMessageSize = UCarProtocolCodec.HEADER_SIZE + 64,
            )
        }
    }

    @Test
    fun protobufCodecPreservesAuthenticationFields() {
        val encoded = ProtoWire.encode {
            int32(1, 1)
            bytes(2, byteArrayOf(4, 5, 6))
            string(8, "Phone")
            bool(9, true)
        }
        val fields = ProtoWire.parse(encoded)

        assertEquals(1, fields.varint(1))
        assertArrayEquals(byteArrayOf(4, 5, 6), fields.bytes(2))
        assertEquals("Phone", fields.string(8))
        assertEquals(1, fields.varint(9))
    }
}
