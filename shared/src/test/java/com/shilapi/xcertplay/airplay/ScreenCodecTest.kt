package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ScreenCodecTest {
    @Test
    fun readsFrameTimeFromScreenHeader() {
        val header = ByteArray(128)
        val timestamp = (3L shl 32) or 0x4000_0000L
        for (index in 0 until 8) {
            header[8 + index] = (timestamp ushr (8 * index)).toByte()
        }
        assertEquals(3_250_000_000L, ScreenCodec.senderNanos(header))

        val nextTimestamp = timestamp + 0x0444_4444L
        for (index in 0 until 8) {
            header[8 + index] = (nextTimestamp ushr (8 * index)).toByte()
        }
        assertEquals(
            16_666_666L,
            ScreenCodec.senderNanos(header) - 3_250_000_000L,
        )
        assertEquals(0L, ScreenCodec.senderNanos(ByteArray(12)))
    }

    @Test
    fun decryptFrameIgnoresUnusedReusableBufferCapacity() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val header = ByteArray(128) { (it * 3).toByte() }
        val plaintext = ByteArray(257) { it.toByte() }
        val sealed = AirPlayCrypto.chachaSeal(
            key,
            AirPlayCrypto.nonce64(7),
            plaintext,
            header,
        )
        val reusableBody = ByteArray(sealed.size + 128) { 0x7f }
        sealed.copyInto(reusableBody)

        val decrypted = ScreenCodec.decryptFrame(
            Chacha20Poly1305Opener(key),
            counter = 7,
            header = header,
            body = reusableBody,
            bodyLength = sealed.size,
        )

        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun clearFrameIsCopiedOutOfReusableInputBuffer() {
        val body = ByteArray(32) { it.toByte() }
        val expected = body.copyOf(8)

        val decoded = ScreenCodec.decryptFrame(
            Chacha20Poly1305Opener(ByteArray(32)),
            counter = 0,
            header = ByteArray(128),
            body = body,
            bodyLength = expected.size,
        )
        body.fill(0)

        assertNotSame(body, decoded)
        assertArrayEquals(expected, decoded)
    }

    @Test
    fun validLengthPrefixesBecomeAnnexBInPlace() {
        val first = byteArrayOf(0x40, 0x01)
        val second = byteArrayOf(0x42, 0x01, 0x02)
        val payload =
            byteArrayOf(0, 0, 0, first.size.toByte()) + first +
                byteArrayOf(0, 0, 0, second.size.toByte()) + second

        val converted = ScreenCodec.lengthPrefixedToAnnexB(payload)

        assertSame(payload, converted)
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + first +
                byteArrayOf(0, 0, 0, 1) + second,
            converted,
        )
    }

    @Test
    fun malformedLengthsLeavePayloadUntouched() {
        val payload = byteArrayOf(0, 0, 0, 5, 0x40, 0x01)
        val original = payload.copyOf()

        assertSame(payload, ScreenCodec.lengthPrefixedToAnnexB(payload))
        assertArrayEquals(original, payload)
    }
}
