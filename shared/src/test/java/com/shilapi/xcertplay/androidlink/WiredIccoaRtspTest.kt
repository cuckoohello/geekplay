package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredIccoaRtspTest {
    @Test
    fun readerParsesHeadersAndExactBody() {
        val body = "wfd_trigger_method: SETUP\r\n".toByteArray(Charsets.US_ASCII)
        val wire = (
            "SET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0\r\n" +
                "CSeq: 17\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "\r\n"
            ).toByteArray(Charsets.US_ASCII) + body

        val message = RtspMessageReader(ByteArrayInputStream(wire)).read()

        assertEquals("SET_PARAMETER", message?.method)
        assertEquals("17", message?.header("CSeq"))
        assertEquals(body.toString(Charsets.US_ASCII), message?.body?.toString(Charsets.US_ASCII))
    }

    @Test
    fun readerRejectsOversizedBody() {
        val wire = (
            "GET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0\r\n" +
                "CSeq: 1\r\n" +
                "Content-Length: 999999\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII)

        assertThrows(IOException::class.java) {
            RtspMessageReader(ByteArrayInputStream(wire)).read()
        }
    }

    @Test
    fun wiredHandshakeAdvertisesTcpAndNegotiatesEncryptedUibc() {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(loopback(), 0))
        }
        val testExecutor = Executors.newSingleThreadExecutor()
        val serverFailure = AtomicReference<Throwable>()
        val handshakeDone = CountDownLatch(1)
        val allowServerClose = CountDownLatch(1)
        val negotiated = AtomicReference<Pair<Int, Boolean>>()
        val readySession = AtomicReference<String>()
        val stopped = AtomicReference<Throwable?>()
        val session = WiredIccoaRtspSession(
            host = LOOPBACK,
            port = server.localPort,
            rtpPort = 15_550,
            display = AndroidLinkDisplayConfig(1920, 720, 160, 30),
            onUibcNegotiated = { port, encrypted -> negotiated.set(port to encrypted) },
            onSessionReady = readySession::set,
            onStopped = stopped::set,
        )

        testExecutor.execute {
            try {
                server.accept().use { socket ->
                    val reader = RtspMessageReader(socket.getInputStream())
                    send(
                        socket,
                        "OPTIONS * RTSP/1.0",
                        listOf("CSeq" to "41", "Require" to "org.wfa.wfd1.0"),
                    )
                    val optionsResponse = requireNotNull(reader.read())
                    assertEquals(200, optionsResponse.statusCode)
                    assertEquals("41", optionsResponse.header("cseq"))

                    val sinkOptions = requireNotNull(reader.read())
                    assertEquals("OPTIONS", sinkOptions.method)
                    respondOk(socket, sinkOptions)

                    val requested = (
                        "wfd_video_formats\r\n" +
                            "wfd_audio_codecs\r\n" +
                            "wfd_client_rtp_ports\r\n" +
                            "wfd_uibc_capability\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    send(
                        socket,
                        "GET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
                        listOf("CSeq" to "42"),
                        requested,
                    )
                    val capabilities = requireNotNull(reader.read())
                    val capabilityBody = capabilities.body.toString(Charsets.US_ASCII)
                    assertTrue(capabilityBody.contains("display=1920:720;dpi=160;fps=30"))
                    assertTrue(capabilityBody.contains("wfd_audio_codecs: AAC 0000000F 00"))
                    assertTrue(capabilityBody.contains("RTP/AVP/TCP;unicast 15550 0"))
                    assertTrue(capabilityBody.contains("uibc_encrypted=true"))
                    assertFalse(capabilityBody.contains("RTP/AVP/UDP"))
                    assertFalse(capabilityBody.contains("ovm_control_capability"))
                    assertFalse(capabilityBody.contains("wfd_standby_resume_capability"))

                    val uibc = (
                        "wfd_uibc_capability: input_category_list=GENERIC;" +
                            "generic_cap_list=SingleTouch;hidc_cap_list=none;" +
                            "port=4321;uibc_encrypted=true\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    send(
                        socket,
                        "SET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
                        listOf("CSeq" to "43"),
                        uibc,
                    )
                    assertEquals(200, requireNotNull(reader.read()).statusCode)

                    val trigger = "wfd_trigger_method: SETUP\r\n".toByteArray(Charsets.US_ASCII)
                    send(
                        socket,
                        "SET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
                        listOf("CSeq" to "44"),
                        trigger,
                    )
                    assertEquals(200, requireNotNull(reader.read()).statusCode)
                    val setup = requireNotNull(reader.read())
                    assertEquals("SETUP", setup.method)
                    assertEquals(
                        "RTP/AVP/TCP;unicast;client_port=15550",
                        setup.header("transport"),
                    )
                    send(
                        socket,
                        "RTSP/1.0 200 OK",
                        listOf(
                            "CSeq" to requireNotNull(setup.header("cseq")),
                            "Session" to "wired-session;timeout=30",
                            "Transport" to "RTP/AVP/TCP;unicast;client_port=15550",
                        ),
                    )
                    val play = requireNotNull(reader.read())
                    assertEquals("PLAY", play.method)
                    assertEquals("wired-session", play.header("session"))
                    respondOk(socket, play)
                    handshakeDone.countDown()
                    allowServerClose.await(2, TimeUnit.SECONDS)
                }
            } catch (error: Throwable) {
                serverFailure.set(error)
                handshakeDone.countDown()
            }
        }

        session.start()
        assertTrue(handshakeDone.await(3, TimeUnit.SECONDS))
        assertNull(serverFailure.get())
        assertEquals(4321 to true, negotiated.get())
        assertEquals("wired-session", readySession.get())
        assertNull(stopped.get())

        session.close()
        allowServerClose.countDown()
        server.close()
        testExecutor.shutdownNow()
    }

    @Test
    fun uibcClientSendsPayloadWithoutAdditionalFraming() {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(loopback(), 0))
            soTimeout = 2_000
        }
        val connected = CountDownLatch(1)
        val client = WiredIccoaUibcClient(LOOPBACK, connected::countDown)
        val payload = """{"type":1,"action":0,"count":1}""".toByteArray(Charsets.UTF_8)

        client.start(server.localPort)
        server.accept().use { socket ->
            socket.soTimeout = 2_000
            assertTrue(connected.await(2, TimeUnit.SECONDS))
            assertTrue(client.send(payload))
            val received = ByteArray(payload.size)
            var offset = 0
            while (offset < received.size) {
                val count = socket.getInputStream().read(received, offset, received.size - offset)
                if (count < 0) throw IOException("UIBC socket ended")
                offset += count
            }
            assertEquals(payload.toString(Charsets.UTF_8), received.toString(Charsets.UTF_8))
        }

        client.close()
        server.close()
    }

    private fun respondOk(socket: Socket, request: RtspMessage) {
        send(
            socket,
            "RTSP/1.0 200 OK",
            listOf("CSeq" to requireNotNull(request.header("cseq"))),
        )
    }

    private fun send(
        socket: Socket,
        startLine: String,
        headers: List<Pair<String, String>>,
        body: ByteArray = ByteArray(0),
    ) {
        val wire = ByteArrayOutputStream()
        wire.write("$startLine\r\n".toByteArray(Charsets.US_ASCII))
        headers.forEach { (name, value) ->
            wire.write("$name: $value\r\n".toByteArray(Charsets.US_ASCII))
        }
        if (body.isNotEmpty()) {
            wire.write("Content-Length: ${body.size}\r\n".toByteArray(Charsets.US_ASCII))
        }
        wire.write("\r\n".toByteArray(Charsets.US_ASCII))
        wire.write(body)
        socket.getOutputStream().apply {
            write(wire.toByteArray())
            flush()
        }
    }

    private fun loopback(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    companion object {
        private const val LOOPBACK = "127.0.0.1"
    }
}
