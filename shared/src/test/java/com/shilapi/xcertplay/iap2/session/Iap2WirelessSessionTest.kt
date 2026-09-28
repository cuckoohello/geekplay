package com.shilapi.xcertplay.iap2.session

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.Iap2LinkEngine
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2WirelessSessionTest {
    @Test
    fun wirelessSessionSendsOnlyMarkerUntilThePhoneSynchronizes() {
        val stream = RecordingStream()
        val session = Iap2Session.openWireless(stream)
        try {
            assertArrayEquals(Iap2LinkEngine.IAP2_MARKER, stream.awaitSent())
            assertTrue(stream.sent.poll(100, TimeUnit.MILLISECONDS) == null)
        } finally {
            session.close()
        }
    }

    @Test
    fun tunnelSessionStartsTheWirelessIap2LinkAsInitiator() {
        val stream = RecordingStream()
        val session = Iap2Session.openTunnel(stream)
        try {
            val initial = stream.awaitSent()
            assertTrue(initial.size > Iap2LinkEngine.IAP2_MARKER.size)
            assertArrayEquals(
                Iap2LinkEngine.IAP2_MARKER,
                initial.copyOfRange(0, Iap2LinkEngine.IAP2_MARKER.size),
            )
        } finally {
            session.close()
        }
    }

    private class RecordingStream : BlockingDuplexByteStream {
        val sent = LinkedBlockingQueue<ByteArray>()
        @Volatile private var closed = false

        override fun send(data: ByteArray) {
            sent.offer(data.copyOf())
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (closed) return ByteArray(0)
            try {
                Thread.sleep(timeoutMillis.coerceAtMost(10))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return if (closed) ByteArray(0) else null
        }

        override fun close() {
            closed = true
        }

        fun awaitSent(): ByteArray =
            requireNotNull(sent.poll(1, TimeUnit.SECONDS)) { "Timed out waiting for iAP2 output" }
    }
}
