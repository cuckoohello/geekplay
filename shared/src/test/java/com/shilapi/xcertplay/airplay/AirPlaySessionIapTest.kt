package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AirPlaySessionIapTest {
    @Test(timeout = 5_000)
    fun setupReplyIsReadableBeforeTunnelCallbackRuns() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            Socket(server.inetAddress, server.localPort).use { phone ->
                phone.soTimeout = 1_000
                val responseAtCallback = CompletableFuture<RtspMessage.Request>()
                val session = session(server.accept(), object : AirPlayMediaHandler {
                    override fun onDataStream(session: AirPlaySession, stream: Map<String, Any?>) =
                        mapOf("type" to 130, "dataPort" to 12345)

                    override fun onSetupResponseSent(session: AirPlaySession) {
                        // This executes on the control thread. An unflushed reply would time out.
                        try {
                            responseAtCallback.complete(readMessage(phone))
                        } catch (error: Exception) {
                            responseAtCallback.completeExceptionally(error)
                        }
                    }
                })
                try {
                    session.start()
                    val body = BplistCodec.encode(mapOf("streams" to listOf(mapOf("type" to 130))))
                    phone.getOutputStream().write(
                        ("SETUP / RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${body.size}\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII) + body,
                    )
                    phone.getOutputStream().flush()
                    val response = responseAtCallback.get(2, TimeUnit.SECONDS)
                    assertEquals("200", response.path)
                    assertEquals("1", response.headers["cseq"])
                    val plist = BplistCodec.decode(response.body) as Map<*, *>
                    val stream = (plist["streams"] as List<*>).single() as Map<*, *>
                    assertEquals(12345L, (stream["dataPort"] as Number).toLong())
                } finally {
                    session.close()
                }
            }
        }
    }

    @Test(timeout = 2_000)
    fun iapSendWithoutEventChannelIsBoundedAndCloseCancelsFurtherSends() {
        val session = session(Socket(), object : AirPlayMediaHandler {})
        try {
            assertFalse(session.sendIapMessage(byteArrayOf(1), 0))
            assertFalse(session.sendIapMessage(byteArrayOf(1), 20))
            session.close()
            assertFalse(session.sendIapMessage(byteArrayOf(1), 1_000))
        } finally {
            session.close()
        }
    }

    @Test
    fun closeBeforeStartCompletesOnceAndPreventsADeferredStart() {
        val ended = AtomicInteger()
        val session = session(
            Socket(),
            object : AirPlayMediaHandler {},
            object : AirPlaySessionListener {
                override fun onSessionEnded(session: AirPlaySession) {
                    ended.incrementAndGet()
                }
            },
        )

        session.close()
        session.close()
        session.start()

        assertTrue(session.awaitClosed(100))
        assertEquals(1, ended.get())
    }

    @Test
    fun mediaCleanupFailurePreventsAConfirmedClose() {
        val session = session(
            Socket(),
            object : AirPlayMediaHandler {
                override fun onSessionClosed(session: AirPlaySession) {
                    throw IllegalStateException("cleanup failed")
                }
            },
        )

        session.close()

        assertFalse(session.awaitClosed(100))
    }

    private fun readMessage(socket: Socket): RtspMessage.Request {
        var bytes = byteArrayOf()
        val buffer = ByteArray(4096)
        while (true) {
            val size = socket.getInputStream().read(buffer)
            check(size > 0) { "Reply ended early" }
            bytes += buffer.copyOf(size)
            RtspMessage.parseMessages(bytes).messages.firstOrNull()?.let { return it }
        }
    }

    private fun session(
        socket: Socket,
        media: AirPlayMediaHandler,
        listener: AirPlaySessionListener = object : AirPlaySessionListener {},
    ) = AirPlaySession(
        socket,
        AirPlayConfig(
            deviceName = "test", deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:01", sourceVersion = "1.0",
            main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
        ),
        AirPlayIdentity.generate(), PairingStore(), null,
        listener, media,
    )
}
