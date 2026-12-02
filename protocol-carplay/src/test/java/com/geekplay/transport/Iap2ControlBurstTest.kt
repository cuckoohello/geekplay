package com.geekplay.transport

import com.geekplay.iap2.wire.Iap2Frame
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2ControlBurstTest {
    @Test
    fun oneWireReadCanQueueMoreThanTheOldEngineAndControlLimits() {
        val peer = Peer()
        val link = Iap2LinkChannel.open(peer)
        try {
            assertTrue(link.awaitReady(2_000))
            peer.burst(join((0 until 300).map { packet(45 + it, byteArrayOf(it.toByte())) }))
            assertTrue(peer.burstProcessed.await(2, TimeUnit.SECONDS))
            for (index in 0 until 300) assertArrayEquals(byteArrayOf(index.toByte()), link.recvControl(2_000))
        } finally {
            link.close()
        }
    }

    @Test
    fun concatenatedCsmFramesKeepTheirOrderAcrossALegitimateBurst() {
        val peer = Peer()
        val csm = Iap2CsmChannel.open(peer)
        try {
            assertTrue(csm.awaitReady(2_000))
            val frames = (0 until 300).map { Iap2Frame(0x5201, byteArrayOf(it.toByte())) }
            peer.burst(packet(45, join(frames.map(Iap2Frame::encodedFrame))))
            assertTrue(peer.burstProcessed.await(2, TimeUnit.SECONDS))
            for (expected in frames) assertEquals(expected, csm.recv(2_000))
        } finally {
            csm.close()
        }
    }

    @Test
    fun raisingTheCountLimitDoesNotRaiseTheControlByteBudget() {
        val peer = Peer()
        val link = Iap2LinkChannel.open(peer)
        try {
            assertTrue(link.awaitReady(2_000))
            peer.burst(join((0 until 19).map { packet(45 + it, ByteArray(60_000)) }))
            assertTrue(peer.closedSignal.await(3, TimeUnit.SECONDS))
            val failure = assertThrows(IOException::class.java) { link.recvControl(1) }
            assertTrue(failure.message.orEmpty().contains("received-control"))
        } finally {
            runCatching { link.close() }
        }
    }

    private class Peer : BlockingDuplexByteStream {
        private val incoming = LinkedBlockingQueue<ByteArray>()
        private val closed = AtomicBoolean(false)
        val closedSignal = CountDownLatch(1)
        val burstProcessed = CountDownLatch(1)
        private var pending: ByteArray? = null
        private var offset = 0
        private var burst: ByteArray? = null
        private var deliveredBurst = false

        init {
            val sync = Iap2LinkEngine(Iap2LinkConfig(maxOutgoing = 4, controlSessionVersion = 2, zeroAcknowledgements = true))
                .peerSynchronization().encode()
            incoming.add(packet(44, sync, control = 0xc0, session = 0))
        }

        fun burst(bytes: ByteArray) {
            burst = bytes
            incoming.add(bytes)
        }

        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (deliveredBurst) { deliveredBurst = false; burstProcessed.countDown() }
            if (closed.get()) return ByteArray(0)
            val bytes = pending ?: incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS)?.also { pending = it; offset = 0 }
                ?: return null
            val end = minOf(bytes.size, offset + maxBytes)
            val result = bytes.copyOfRange(offset, end)
            offset = end
            if (end == bytes.size) {
                pending = null
                if (bytes === burst) deliveredBurst = true
            }
            return result
        }

        override fun close() {
            closed.set(true)
            closedSignal.countDown()
            incoming.offer(ByteArray(0))
        }
    }

    private companion object {
        fun packet(sequence: Int, payload: ByteArray, control: Int = 0x40, session: Int = 10): ByteArray {
            val size = 10 + payload.size
            val header = byteArrayOf(0xff.toByte(), 0x5a, (size ushr 8).toByte(), size.toByte(),
                control.toByte(), sequence.toByte(), 99, session.toByte(), 0)
            header[8] = (-header.take(8).sumOf { it.toInt() and 255 }).toByte()
            return header + payload + (-payload.sumOf { it.toInt() and 255 }).toByte()
        }

        fun join(parts: List<ByteArray>): ByteArray = ByteArrayOutputStream().apply { parts.forEach(::write) }.toByteArray()
    }
}
