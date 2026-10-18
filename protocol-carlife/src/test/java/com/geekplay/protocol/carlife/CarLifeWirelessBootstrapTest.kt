package com.geekplay.protocol.carlife

import com.geekplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.util.ArrayDeque
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class CarLifeWirelessBootstrapTest {
    @Test
    fun bootstrapRespondsToNegotiationAndReturnsNumericPhoneAddress() {
        val stream = FakeStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x0c) + "192.168.49.2".toByteArray(),
            ),
        )

        val result = CarLifeWirelessBootstrap(
            stream = stream,
            peerDeviceName = "GeekPlay",
            wifiFrequency = CarLifeWifiFrequency.GHZ_5,
        ).awaitPhoneAddress(1_000)

        assertEquals("192.168.49.2", result.phoneAddress)
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.infoResponse(CarLifeWifiFrequency.GHZ_5),
            stream.sent.removeFirst(),
        )
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.targetResponse("GeekPlay"),
            stream.sent.removeFirst(),
        )
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.ipRequest(),
            stream.sent.removeFirst(),
        )
    }

    @Test
    fun emptyPhoneAddressIsRetriedWithoutDroppingTheBootstrap() {
        val stream = FakeStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x00),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x0b) + "192.168.1.7".toByteArray(),
            ),
        )

        val result = CarLifeWirelessBootstrap(
            stream = stream,
            peerDeviceName = "GeekPlay",
        ).awaitPhoneAddress(1_000)

        assertEquals("192.168.1.7", result.phoneAddress)
        assertEquals(3, stream.sent.size)
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.ipRequest(),
            stream.sent.last(),
        )
    }

    @Test
    fun ipRequestWaitsUntilTheWifiDirectPeerHasJoined() {
        val stream = FakeStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x0c) + "192.168.49.2".toByteArray(),
            ),
        )
        var peerChecks = 0

        val result = CarLifeWirelessBootstrap(
            stream = stream,
            peerDeviceName = "GeekPlay",
            isPeerReady = {
                peerChecks += 1
                peerChecks >= 3
            },
        ).awaitPhoneAddress(2_000)

        assertEquals("192.168.49.2", result.phoneAddress)
        assertEquals(3, peerChecks)
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.targetResponse("GeekPlay"),
            stream.sent.removeFirst(),
        )
        assertFalse(stream.sent.isEmpty())
        assertArrayEquals(
            CarLifeWirelessBootstrapCodec.ipRequest(),
            stream.sent.removeFirst(),
        )
    }

    @Test
    fun hostNamesAreRejectedInsteadOfBeingResolvedOnAnArbitraryNetwork() {
        assertThrows(IOException::class.java) {
            CarLifeWirelessBootstrapCodec.phoneIpv4OrNull(
                byteArrayOf(0x0a, 0x0b) + "phone.local".toByteArray(),
            )
        }
    }

    @Test
    fun responseFramesMatchThePinnedCarLifeFourPointZeroLayout() {
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x04, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x02,
                0x08, 0x03, 0x10, 0x01,
            ),
            CarLifeWirelessBootstrapCodec.infoResponse(CarLifeWifiFrequency.GHZ_5),
        )
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x04, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x02,
                0x08, 0x03, 0x10, 0x00,
            ),
            CarLifeWirelessBootstrapCodec.infoResponse(CarLifeWifiFrequency.GHZ_2_4),
        )
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x02, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x02,
                0x08, 0x03,
            ),
            CarLifeWirelessBootstrapCodec.infoResponse(),
        )
        assertArrayEquals(
            byteArrayOf(
                0x00, 0x00, 0x00, 0x00,
                0x00, 0x10, 0x80.toByte(), 0x06,
            ),
            CarLifeWirelessBootstrapCodec.ipRequest(),
        )
    }

    private class FakeStream(vararg packets: ByteArray) : BlockingDuplexByteStream {
        private val incoming = ArrayDeque(packets.toList())
        val sent = ArrayDeque<ByteArray>()
        private var remainder = ByteArray(0)

        override fun send(data: ByteArray) {
            sent.addLast(data.copyOf())
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val output = ByteArray(maxBytes)
            val count = recvInto(output, 0, output.size, timeoutMillis) ?: return null
            return output.copyOf(count)
        }

        override fun recvInto(
            target: ByteArray,
            offset: Int,
            maxBytes: Int,
            timeoutMillis: Long,
        ): Int? {
            if (remainder.isEmpty()) {
                remainder = incoming.pollFirst() ?: return null
            }
            val count = minOf(maxBytes, remainder.size)
            remainder.copyInto(target, offset, 0, count)
            remainder = remainder.copyOfRange(count, remainder.size)
            return count
        }

        override fun close() = Unit
    }
}
