package com.shilapi.xcertplay.androidlink

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AoaSocketMultiplexerTest {
    @Test
    fun rtspAndUibcServersMakeNetworkReadyAndRequestRtp() {
        val stream = FakeStream()
        val ready = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val mux = AoaSocketMultiplexer(stream, ready::countDown, failure::set)
        mux.start()

        assertEquals(
            "AOA bootstrap incomplete: frames=0 ready=none missing=RTSP(7236),UIBC(4321)",
            mux.networkReadiness().diagnosticDetail(),
        )
        stream.receive(createServer(AoaSocketMultiplexer.RTSP_PORT, messageType = 2))
        waitUntil {
            mux.networkReadiness().readyPorts == setOf(AoaSocketMultiplexer.RTSP_PORT)
        }
        assertEquals(
            "AOA bootstrap incomplete: frames=1 ready=RTSP(7236) missing=UIBC(4321)",
            mux.networkReadiness().diagnosticDetail(),
        )
        stream.receive(createServer(AoaSocketMultiplexer.UIBC_PORT, messageType = 2))

        assertTrue(ready.await(2, TimeUnit.SECONDS))
        assertEquals(
            "AOA bootstrap incomplete: frames=2 ready=RTSP(7236),UIBC(4321) missing=none",
            mux.networkReadiness().diagnosticDetail(),
        )
        val outgoing = readOutgoingFrame(stream)
        val create = decodeCreate(outgoing)
        assertEquals(AoaSocketMultiplexer.RTP_PORT, create.port)
        assertEquals(1, create.socketType)
        assertEquals(2, create.messageType)
        assertNull(failure.get())
        mux.close()
    }

    @Test
    fun expectedLocalCertificateEofDoesNotFailTheUsbSession() {
        val stream = FakeStream()
        val failure = AtomicReference<Throwable>()
        val mux = AoaSocketMultiplexer(stream, {}, failure::set)
        mux.start()
        stream.receive(createServer(AoaSocketMultiplexer.CERT_PORT, messageType = 1))

        val socket = connectWithRetry(AoaSocketMultiplexer.CERT_PORT)
        socket.getOutputStream().use { output ->
            output.write(
                UCarProtocolCodec.encode(
                    UCarMessage(
                        sequenceId = 1,
                        sourceIsPhone = false,
                        dataFormat = UCarDataFormat.PROTOBUF,
                        messageType = UCarMessageType.SEND,
                        category = UCarCategory.CERTIFICATE,
                        method = 1,
                    ),
                ),
            )
        }
        socket.close()
        val header = stream.sent.poll(2, TimeUnit.SECONDS)
        val body = stream.sent.poll(2, TimeUnit.SECONDS)
        assertEquals(AoaMuxCodec.HEADER_SIZE, header.size)
        assertTrue(body.isNotEmpty())
        assertTrue(stream.sent.poll(2, TimeUnit.SECONDS).isNotEmpty())
        Thread.sleep(100)
        assertNull(failure.get())
        mux.close()
    }
    @Test
    fun outgoingCreateSocketSeparatesHeaderAndBodyUsbTransfers() {
        val stream = FakeStream()
        val failure = AtomicReference<Throwable>()
        val mux = AoaSocketMultiplexer(stream, {}, failure::set)
        mux.start()

        mux.requestPeerServer(AoaSocketMultiplexer.AUTH_PORT, usesUCarMessages = true)

        val header = stream.sent.poll(2, TimeUnit.SECONDS)
        val body = stream.sent.poll(2, TimeUnit.SECONDS)
        assertEquals(AoaMuxCodec.HEADER_SIZE, header.size)
        assertEquals(AoaMuxCodec.CREATE_SOCKET_BODY_SIZE, body.size)
        assertEquals(
            AoaSocketMultiplexer.AUTH_PORT,
            AoaMuxCodec.decodeCreateSocket(body).port,
        )
        assertNull(stream.sent.poll(100, TimeUnit.MILLISECONDS))
        assertNull(failure.get())
        mux.close()
    }

    @Test
    fun closeBeforeStartIsFinalAndClosesUsbStream() {
        val stream = FakeStream()
        val mux = AoaSocketMultiplexer(stream, {}, {})

        mux.close()
        mux.start()

        assertTrue(stream.closed)
        assertThrows(IOException::class.java) {
            mux.requestPeerServer(AoaSocketMultiplexer.AUTH_PORT, usesUCarMessages = true)
        }
    }

    private fun createServer(port: Int, messageType: Int): ByteArray =
        AoaMuxCodec.encodeCreateSocket(
            AoaCreateSocket(
                port = port,
                channelId = -1,
                socketType = 1,
                messageType = messageType,
            ),
        )

    private fun decodeCreate(bytes: ByteArray): AoaCreateSocket {
        val (_, size) = AoaMuxCodec.decodeHeader(bytes.copyOfRange(0, 8))
        return AoaMuxCodec.decodeCreateSocket(bytes.copyOfRange(8, 8 + size))
    }

    private fun readOutgoingFrame(stream: FakeStream): ByteArray {
        val header = stream.sent.poll(2, TimeUnit.SECONDS)
        val (_, payloadSize) = AoaMuxCodec.decodeHeader(header)
        val body = stream.sent.poll(2, TimeUnit.SECONDS)
        assertTrue(body.size >= payloadSize)
        return header + body
    }

    private fun connectWithRetry(port: Int): Socket {
        var last: Throwable? = null
        repeat(40) {
            try {
                return Socket().apply {
                    connect(
                        InetSocketAddress(
                            InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
                            port,
                        ),
                        50,
                    )
                }
            } catch (error: Throwable) {
                last = error
                Thread.sleep(25)
            }
        }
        throw AssertionError("Could not connect test socket", last)
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(100) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Condition was not met")
    }

    private class FakeStream : BlockingDuplexByteStream {
        private val incoming = LinkedBlockingQueue<ByteArray>()
        val sent = LinkedBlockingQueue<ByteArray>()
        private var remainder = ByteArray(0)
        var closed = false
            private set

        fun receive(bytes: ByteArray) {
            incoming.put(bytes)
        }

        override fun send(data: ByteArray) {
            sent.put(data.copyOf())
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            val available = if (remainder.isNotEmpty()) {
                remainder
            } else {
                incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS) ?: return null
            }
            val count = minOf(maxBytes, available.size)
            val result = available.copyOfRange(0, count)
            remainder = available.copyOfRange(count, available.size)
            return result
        }

        override fun close() {
            closed = true
        }
    }
}
