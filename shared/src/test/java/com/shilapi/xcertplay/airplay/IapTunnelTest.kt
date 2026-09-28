package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IapTunnelTest {
    @Test
    fun fragmentedEncryptedCommPackageIsDelivered() {
        val key = ByteArray(32) { it.toByte() }
        val received = LinkedBlockingQueue<ByteArray>()
        val tunnel = IapTunnel(key, InetAddress.getByName("127.0.0.1"))

        try {
            val port = tunnel.listen(
                object : IapTunnel.Listener {
                    override fun onIap(bytes: ByteArray) {
                        received.offer(bytes)
                    }
                },
            )
            val payload = byteArrayOf(1, 2, 3, 4)
            val wire = encryptedFrame(key, commPackage(payload))
            Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
                socket.getOutputStream().apply {
                    write(wire, 0, 3)
                    flush()
                    write(wire, 3, wire.size - 3)
                    flush()
                }
            }

            assertArrayEquals(
                payload,
                requireNotNull(received.poll(1, TimeUnit.SECONDS)) { "No iAP payload received" },
            )
        } finally {
            tunnel.close()
        }
    }

    @Test
    fun invalidPackageLengthTerminatesTunnel() {
        val failures = LinkedBlockingQueue<Throwable>()
        val key = ByteArray(32) { (it * 3).toByte() }
        val tunnel = IapTunnel(key, InetAddress.getByName("127.0.0.1"))

        try {
            val port = tunnel.listen(
                object : IapTunnel.Listener {
                    override fun onClosed(cause: Throwable?) {
                        cause?.let(failures::offer)
                    }
                },
            )
            val malformed = ByteArray(32)
            writeU32Be(malformed, 0, 31)
            Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
                socket.getOutputStream().write(encryptedFrame(key, malformed))
                socket.getOutputStream().flush()
            }

            val failure = requireNotNull(failures.poll(1, TimeUnit.SECONDS)) {
                "Malformed iAP package did not close the tunnel"
            }
            assertTrue(failure.message.orEmpty().contains("invalid package size"))
        } finally {
            tunnel.close()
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

    private companion object {
        const val PACKAGE_HEADER_BYTES = 32
    }
}
