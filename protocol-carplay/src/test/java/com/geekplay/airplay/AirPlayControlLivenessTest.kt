package com.geekplay.airplay

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AirPlayControlLivenessTest {
    @Test(timeout = 20_000)
    fun silentPeerClosesWhileTcpRemainsOpenAndNotifiesOnce() {
        Peer().use { peer ->
            val streams = BplistCodec.encode(
                mapOf("streams" to listOf(mapOf("type" to 110))),
            )
            peer.request("SETUP", "/stream", 1, streams)
            peer.request("POST", "/feedback", 2)
            assertFalse(peer.ended.await(500, TimeUnit.MILLISECONDS))
            assertTrue(peer.ended.await(12, TimeUnit.SECONDS))
            assertEquals(-1, peer.client.getInputStream().read())
            peer.session.close()
            assertEquals(1, peer.closeCount.get())
            assertTrue(peer.closeReason.contains("peer activity timeout"))
        }
    }

    @Test(timeout = 10_000)
    fun plaintextAndEncryptedFramesSurvivePollsBetweenHeaderAndBody() {
        for (encrypted in listOf(false, true)) {
            Peer(encrypted).use { peer ->
                val body = byteArrayOf(1, 2, 3, 4)
                val message = peer.encode(peer.wire("POST", "/ignored", 7, body))
                val output = peer.client.getOutputStream()
                // One byte of the encrypted length (or clear RTSP header), then a partial
                // record/message, each followed by a real read timeout on the server.
                for ((start, end) in listOf(0 to 1, 1 to message.size - 2)) {
                    output.write(message, start, end - start)
                    output.flush()
                    assertFalse(peer.ended.await(1_200, TimeUnit.MILLISECONDS))
                }
                output.write(message, message.size - 2, 2)
                output.flush()
                assertEquals("7", peer.response().headers["cseq"])
                // A second encrypted message exercises nonce continuity after the split.
                assertEquals("8", peer.request("POST", "/ignored", 8).headers["cseq"])
                assertEquals(0, peer.closeCount.get())
            }
        }
    }

    @Test(timeout = 10_000)
    fun oversizedRtspHeaderClosesControlWithProtocolReason() {
        Peer().use { peer ->
            peer.client.getOutputStream().apply {
                write(ByteArray(RtspMessage.MAX_HEADER_BYTES + 1) { 'a'.code.toByte() })
                flush()
            }

            assertTrue(peer.ended.await(5, TimeUnit.SECONDS))
            assertEquals(1, peer.closeCount.get())
            assertTrue(peer.closeReason.contains("control RTSP protocol violation"))
        }
    }

    private class Peer(encrypted: Boolean = false) : Closeable {
        val client: Socket
        val session: AirPlaySession
        val ended = CountDownLatch(1)
        val closeCount = AtomicInteger()
        @Volatile var closeReason = ""
        private val peerCipher = if (encrypted) ControlCipher(ByteArray(32) { 1 }, ByteArray(32) { 2 }) else null
        private var encryptedRest = ByteArray(0)
        private var plaintextRest = ByteArray(0)

        init {
            val accepted = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                client = Socket(server.inetAddress, server.localPort).apply { soTimeout = 3_000 }
                server.accept()
            }
            session = AirPlaySession(
                socket = accepted,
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
                listener = object : AirPlaySessionListener {
                    override fun onSessionEnded(session: AirPlaySession) {
                        closeCount.incrementAndGet()
                        ended.countDown()
                    }
                    override fun onDebugLog(message: String) {
                        if (message.startsWith("airplay control closing")) closeReason = message
                    }
                },
                media = object : AirPlayMediaHandler {
                    override fun onScreen(session: AirPlaySession, type: Int, stream: Map<String, Any?>) = 1234
                },
            )
            if (encrypted) session.cipher = ControlCipher(ByteArray(32) { 2 }, ByteArray(32) { 1 })
            session.start()
        }

        fun wire(method: String, path: String, cseq: Int, body: ByteArray): ByteArray =
            ("$method $path RTSP/1.0\r\nCSeq: $cseq\r\nContent-Length: ${body.size}\r\n\r\n")
                .toByteArray(Charsets.US_ASCII) + body

        fun encode(bytes: ByteArray): ByteArray = peerCipher?.encrypt(bytes) ?: bytes

        fun request(method: String, path: String, cseq: Int, body: ByteArray = ByteArray(0)): RtspMessage.Request {
            client.getOutputStream().apply {
                write(encode(wire(method, path, cseq, body)))
                flush()
            }
            return response()
        }

        fun response(): RtspMessage.Request {
            val buffer = ByteArray(4096)
            while (true) {
                val parsed = RtspMessage.parseMessages(plaintextRest)
                plaintextRest = parsed.rest
                if (parsed.messages.isNotEmpty()) return parsed.messages.single()
                val count = client.getInputStream().read(buffer)
                check(count > 0) { "Server closed before replying" }
                if (peerCipher != null) {
                    encryptedRest += buffer.copyOf(count)
                    val decoded = peerCipher.decrypt(encryptedRest)
                    encryptedRest = decoded.rest
                    plaintextRest += decoded.data
                } else {
                    plaintextRest += buffer.copyOf(count)
                }
            }
        }

        override fun close() {
            session.close()
            client.close()
        }
    }
}
