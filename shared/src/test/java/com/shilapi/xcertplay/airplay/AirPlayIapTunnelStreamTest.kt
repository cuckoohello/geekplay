package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.Socket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayIapTunnelStreamTest {
    @Test
    fun inputConnectionCloseKeepsEventChannelAvailableForOutboundIap() {
        val sent = mutableListOf<ByteArray>()
        val session = testSession()
        val bridge = AirPlayIapTunnelStream(
            session = session,
            tunnel = IapTunnel(ByteArray(32)),
            sendCommand = { data, _ ->
                sent += data.copyOf()
                true
            },
        )

        try {
            val port = bridge.listen()
            Socket(InetAddress.getByName("127.0.0.1"), port).use { }

            val payload = byteArrayOf(1, 2, 3)
            bridge.send(payload)

            assertEquals(1, sent.size)
            assertArrayEquals(payload, sent.single())
        } finally {
            bridge.close()
            session.close()
        }
    }

    @Test
    fun inboundIapBytesRespectRequestedReadSize() {
        val key = ByteArray(32) { (it * 5).toByte() }
        val session = testSession()
        val bridge = AirPlayIapTunnelStream(
            session = session,
            tunnel = IapTunnel(key),
            sendCommand = { _, _ -> true },
        )

        try {
            val port = bridge.listen()
            val payload = byteArrayOf(9, 8, 7, 6)
            Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
                socket.getOutputStream().write(encryptedFrame(key, commPackage(payload)))
                socket.getOutputStream().flush()
            }

            assertArrayEquals(byteArrayOf(9, 8), bridge.recv(2, 1_000))
            assertArrayEquals(byteArrayOf(7, 6), bridge.recv(2, 1_000))
            assertTrue(bridge.recv(2, 20) == null)
        } finally {
            bridge.close()
            session.close()
        }
    }

    private fun commPackage(payload: ByteArray): ByteArray =
        ByteArray(PACKAGE_HEADER_BYTES + payload.size).also { packet ->
            writeU32Be(packet, 0, packet.size)
            packet[16] = 'c'.code.toByte()
            packet[17] = 'o'.code.toByte()
            packet[18] = 'm'.code.toByte()
            packet[19] = 'm'.code.toByte()
            payload.copyInto(packet, PACKAGE_HEADER_BYTES)
        }

    private fun encryptedFrame(key: ByteArray, plaintext: ByteArray): ByteArray {
        val header = byteArrayOf(
            (plaintext.size and 0xff).toByte(),
            ((plaintext.size ushr 8) and 0xff).toByte(),
        )
        return concatBytes(
            header,
            AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(0), plaintext, header),
        )
    }

    private fun writeU32Be(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun testSession(): AirPlaySession = AirPlaySession(
        socket = Socket(),
        config = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:01",
            sourceVersion = "1.0",
            main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
        ),
        identity = AirPlayIdentity.generate(),
        pairings = PairingStore(),
        mfi = null,
        listener = object : AirPlaySessionListener {},
        media = object : AirPlayMediaHandler {},
    )

    private companion object {
        const val PACKAGE_HEADER_BYTES = 32
    }
}
