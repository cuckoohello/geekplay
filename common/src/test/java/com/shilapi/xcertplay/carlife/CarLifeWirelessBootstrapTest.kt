package com.shilapi.xcertplay.carlife

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.ArrayDeque
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeWirelessBootstrapTest {
    @Test
    fun infoResponseMatchesCarLifeShortCommandAndProtobufLayout() {
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x04, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x02,
                0x08, 0x03, 0x10, 0x01,
            ),
            CarLifeWirelessBootstrapCodec.infoResponse(),
        )
    }

    @Test
    fun targetResponseCarriesExactWifiDirectDeviceName() {
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x0c, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x05,
                0x0a, 0x08,
                'G'.code.toByte(),
                'e'.code.toByte(),
                'e'.code.toByte(),
                'k'.code.toByte(),
                'P'.code.toByte(),
                'l'.code.toByte(),
                'a'.code.toByte(),
                'y'.code.toByte(),
                0x12, 0x00,
            ),
            CarLifeWirelessBootstrapCodec.targetResponse("GeekPlay"),
        )
    }

    @Test
    fun ipRequestMatchesReferenceServiceNumber() {
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x00, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x06,
            ),
            CarLifeWirelessBootstrapCodec.ipRequest(),
        )
    }

    @Test
    fun fragmentedFrameReadPreservesServiceAndPayload() {
        val encoded = CarLifeWirelessBootstrapCodec.frame(
            CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
            byteArrayOf(0x0a, 0x0c) + "192.168.49.2".toByteArray(),
        )
        val stream = FakeStream(
            encoded.copyOfRange(0, 1),
            encoded.copyOfRange(1, 7),
            encoded.copyOfRange(7, 10),
            encoded.copyOfRange(10, encoded.size),
        )

        val frame = CarLifeWirelessFrameReader(stream).read(1_000)

        assertEquals(CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE, frame.serviceType)
        assertEquals("192.168.49.2", CarLifeWirelessBootstrapCodec.phoneIpv4(frame.payload))
    }

    @Test
    fun phoneIpParserSkipsUnknownFieldsAndRejectsHostNames() {
        val payload = byteArrayOf(0x10, 0x01, 0x0a, 0x0b) +
            "192.168.1.7".toByteArray()
        assertEquals("192.168.1.7", CarLifeWirelessBootstrapCodec.phoneIpv4(payload))

        assertThrows(IOException::class.java) {
            CarLifeWirelessBootstrapCodec.phoneIpv4(
                byteArrayOf(0x0a, 0x0b) + "phone.local".toByteArray(),
            )
        }
    }

    @Test
    fun emptyPhoneIpCanBeRetriedByBootstrapController() {
        assertNull(
            CarLifeWirelessBootstrapCodec.phoneIpv4OrNull(
                byteArrayOf(0x0a, 0x00),
            ),
        )
    }

    @Test
    fun wirelessStatusParserReadsFieldOneAndSkipsUnknownFields() {
        assertEquals(
            3,
            CarLifeWirelessBootstrapCodec.wirelessStatus(
                byteArrayOf(0x10, 0x07, 0x08, 0x03),
            ),
        )
        assertEquals(0, CarLifeWirelessBootstrapCodec.wirelessStatus(ByteArray(0)))
        assertTrue(
            CarLifeWirelessBootstrapCodec.isKnownService(
                CarLifeWirelessBootstrapCodec.WIRELESS_STATUS_RESPONSE,
            ),
        )
        assertTrue(
            CarLifeWirelessBootstrapCodec.isKnownService(
                CarLifeWirelessBootstrapCodec.WIRELESS_BLUETOOTH_AUDIO_ENABLE,
            ),
        )
    }

    private class FakeStream(vararg chunks: ByteArray) : BlockingDuplexByteStream {
        private val incoming = ArrayDeque(chunks.toList())

        override fun send(data: ByteArray) = Unit

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val chunk = incoming.pollFirst() ?: return null
            if (chunk.size <= maxBytes) return chunk
            incoming.addFirst(chunk.copyOfRange(maxBytes, chunk.size))
            return chunk.copyOf(maxBytes)
        }

        override fun close() = Unit
    }
}
