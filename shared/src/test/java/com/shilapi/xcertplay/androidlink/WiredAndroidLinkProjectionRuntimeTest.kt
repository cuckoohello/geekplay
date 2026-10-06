package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredAndroidLinkProjectionRuntimeTest {
    @Test
    fun runtimeCompletesHandshakeAndEncryptsMappedTouch() {
        val rtspServer = serverSocket()
        val uibcServer = serverSocket()
        val executor = Executors.newFixedThreadPool(2)
        val failure = AtomicReference<Throwable>()
        val handshakeReady = CountDownLatch(1)
        val uibcReady = CountDownLatch(1)
        val allowServersToClose = CountDownLatch(1)
        val uibcSocket = AtomicReference<Socket>()
        val key = ByteArray(16) { it.toByte() }
        val runtime = WiredAndroidLinkProjectionRuntime(
            host = LOOPBACK,
            rtspPort = rtspServer.localPort,
            rtpPort = 0,
        )

        executor.execute {
            try {
                rtspServer.accept().use { socket ->
                    runSourceHandshake(socket, uibcServer.localPort)
                    handshakeReady.countDown()
                    allowServersToClose.await(3, TimeUnit.SECONDS)
                }
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
                handshakeReady.countDown()
            }
        }
        executor.execute {
            try {
                uibcSocket.set(uibcServer.accept())
                uibcReady.countDown()
                allowServersToClose.await(3, TimeUnit.SECONDS)
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
                uibcReady.countDown()
            }
        }

        assertTrue(
            runtime.start(
                display = AndroidLinkDisplayConfig(1920, 720, 160, 30),
                sessionKey = key,
                listener = NoOpProjectionListener,
            ),
        )
        assertTrue(handshakeReady.await(3, TimeUnit.SECONDS))
        assertTrue(uibcReady.await(3, TimeUnit.SECONDS))
        assertNull(failure.get())
        assertTrue(
            waitUntil {
                runtime.diagnosticDetail()?.contains("rtsp=PLAYING") == true
            },
        )
        val diagnostics = requireNotNull(runtime.diagnosticDetail())
        assertTrue(diagnostics.contains("rtsp=PLAYING"))
        assertTrue(diagnostics.contains("rtpConnected=false"))
        assertTrue(diagnostics.contains("rtpPackets=0"))
        assertTrue(diagnostics.contains("tsPayloads=0"))
        assertTrue(diagnostics.contains("videoConfigured=false"))
        assertNull(runtime.startupFailure())

        assertTrue(
            runtime.sendTouch(
                action = 2,
                displayWidth = 100,
                displayHeight = 50,
                sourceWidth = 200,
                sourceHeight = 100,
                pointers = listOf(AndroidLinkTouchPoint(id = 7, x = 25, y = 10)),
            ),
        )
        val encrypted = readEncryptedMessage(requireNotNull(uibcSocket.get()).getInputStream())
        val clearText = UCarAesGcm.decrypt(key, encrypted).toString(Charsets.UTF_8)
        assertTrue(clearText.contains("\"type\":1"))
        assertTrue(clearText.contains("\"action\":2"))
        assertTrue(clearText.contains("\"trackID0\":7"))
        assertTrue(clearText.contains("\"x0\":50"))
        assertTrue(clearText.contains("\"y0\":20"))

        runtime.close()
        assertFalse(
            runtime.sendTouch(
                action = 0,
                displayWidth = 100,
                displayHeight = 50,
                sourceWidth = 200,
                sourceHeight = 100,
                pointers = emptyList(),
            ),
        )
        allowServersToClose.countDown()
        runCatching { uibcSocket.get()?.close() }
        rtspServer.close()
        uibcServer.close()
        executor.shutdownNow()
        assertNull(failure.get())
    }

    @Test
    fun occupiedRtpPortReportsStableListenerFailureCode() {
        val occupiedRtpPort = serverSocket()
        val runtime = WiredAndroidLinkProjectionRuntime(
            host = LOOPBACK,
            rtspPort = 9,
            rtpPort = occupiedRtpPort.localPort,
        )

        assertFalse(
            runtime.start(
                display = AndroidLinkDisplayConfig(1920, 720, 160, 30),
                sessionKey = ByteArray(16),
                listener = NoOpProjectionListener,
            ),
        )

        val failure = requireNotNull(runtime.startupFailure())
        assertEquals(AndroidLinkFailureCode.RTP_LISTEN_FAILED, failure.code)
        assertTrue(failure.error.message.orEmpty().contains(occupiedRtpPort.localPort.toString()))

        runtime.close()
        occupiedRtpPort.close()
    }

    private fun runSourceHandshake(socket: Socket, uibcPort: Int) {
        val reader = RtspMessageReader(socket.getInputStream())
        send(socket, "OPTIONS * RTSP/1.0", listOf("CSeq" to "101"))
        requireNotNull(reader.read())
        respondOk(socket, requireNotNull(reader.read()))

        val requested = "wfd_video_formats\r\nwfd_client_rtp_ports\r\n"
            .toByteArray(Charsets.US_ASCII)
        send(
            socket,
            "GET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
            listOf("CSeq" to "102"),
            requested,
        )
        requireNotNull(reader.read())

        val uibc = (
            "wfd_uibc_capability: input_category_list=GENERIC;" +
                "generic_cap_list=SingleTouch;hidc_cap_list=none;" +
                "port=$uibcPort;uibc_encrypted=true\r\n"
            ).toByteArray(Charsets.US_ASCII)
        send(
            socket,
            "SET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
            listOf("CSeq" to "103"),
            uibc,
        )
        requireNotNull(reader.read())

        val trigger = "wfd_trigger_method: SETUP\r\n".toByteArray(Charsets.US_ASCII)
        send(
            socket,
            "SET_PARAMETER rtsp://sink/wfd1.0 RTSP/1.0",
            listOf("CSeq" to "104"),
            trigger,
        )
        require(requireNotNull(reader.read()).statusCode == 200)
        val setup = requireNotNull(reader.read())
        require(setup.method == "SETUP")
        send(
            socket,
            "RTSP/1.0 200 OK",
            listOf(
                "CSeq" to requireNotNull(setup.header("cseq")),
                "Session" to "runtime-session",
            ),
        )
        respondOk(socket, requireNotNull(reader.read()))
    }

    private fun readEncryptedMessage(input: InputStream): ByteArray {
        val ivLengthBytes = input.readExactly(4)
        val ivLength = ByteBuffer.wrap(ivLengthBytes).order(ByteOrder.BIG_ENDIAN).int
        require(ivLength in 1..32)
        val iv = input.readExactly(ivLength)
        val payloadLengthBytes = input.readExactly(4)
        val payloadLength = ByteBuffer.wrap(payloadLengthBytes).order(ByteOrder.BIG_ENDIAN).int
        require(payloadLength in 16..4096)
        val payload = input.readExactly(payloadLength)
        return ivLengthBytes + iv + payloadLengthBytes + payload
    }

    private fun InputStream.readExactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = read(bytes, offset, size - offset)
            if (count < 0) throw IOException("Socket ended")
            offset += count
        }
        return bytes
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

    private fun serverSocket(): ServerSocket = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(loopback(), 0))
        soTimeout = 3_000
    }

    private fun loopback(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun waitUntil(
        timeoutMillis: Long = 3_000L,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }

    private object NoOpProjectionListener : AndroidLinkProjectionListener {
        override fun onVideoConfigured(mimeType: String, width: Int, height: Int) = Unit
        override fun onVideoData(data: ByteArray) = Unit
        override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) = Unit
        override fun onAudioData(audioType: Int, data: ByteArray) = Unit
        override fun onProjectionStopped() = Unit
    }

    companion object {
        private const val LOOPBACK = "127.0.0.1"
    }
}
