package com.geekplay.network

import com.geekplay.transport.EthernetIpv6Codec
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class Ipv6NcmBridgeTest {
    @Test
    fun forwardsBothDirectionsUntilTheBridgeCloses() {
        val fixture = Fixture()
        val bridge = fixture.bridge()
        try {
            bridge.start()
            fixture.forwardBothDirections()
        } finally {
            bridge.close()
        }
        assertTrue(fixture.errors.isEmpty())
    }

    @Test
    fun closesTunThenWaitsForTheOutputPumpBeforeClosingNcm() {
        val fixture = Fixture()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        fixture.ncm.onSend = {
            entered.countDown()
            assertTrue(release.await(3, TimeUnit.SECONDS))
            fixture.events += "send-finished"
        }
        val bridge = fixture.bridge()
        val worker = Executors.newSingleThreadExecutor()
        try {
            bridge.start()
            fixture.tun.packets.offer(packet())
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val closing = worker.submit { bridge.close() }
            assertTrue(fixture.tun.closed.await(1, TimeUnit.SECONDS))
            assertFalse(fixture.ncm.isClosed.get())
            assertFalse(closing.isDone)
            release.countDown()
            closing.get(3, TimeUnit.SECONDS)
            assertEquals(listOf("tun-closed", "send-finished", "ncm-closed"), fixture.events.toList())
            assertTrue(fixture.errors.isEmpty())
        } finally {
            release.countDown()
            bridge.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun closeBeforeStartReleasesBothResourcesOnceAndPreventsRestart() {
        val fixture = Fixture()
        val bridge = fixture.bridge()
        bridge.close()
        bridge.close()
        assertEquals(listOf("tun-closed", "ncm-closed"), fixture.events.toList())
        assertEquals(1, fixture.tun.closes.get())
        assertEquals(1, fixture.ncm.closes.get())
        assertThrows(IllegalStateException::class.java) { bridge.start() }
    }

    @Test
    fun cleanupAttemptsBothResourcesAndPreservesTheFirstFailure() {
        val fixture = Fixture()
        val tunFailure = IOException("tun close failed")
        val ncmFailure = IOException("ncm close failed")
        fixture.tun.closeFailure = tunFailure
        fixture.ncm.closeFailure = ncmFailure
        val bridge = fixture.bridge()
        val failure = assertThrows(IOException::class.java) { bridge.close() }
        assertEquals(tunFailure, failure)
        assertArrayEquals(arrayOf(ncmFailure), failure.suppressed)
        assertEquals(listOf("tun-closed", "ncm-closed"), fixture.events.toList())
        bridge.close()
        assertEquals(1, fixture.tun.closes.get())
        assertEquals(1, fixture.ncm.closes.get())
    }

    @Test
    fun aPumpCanRequestCloseDuringStartupWithoutWaitingOnItself() {
        val fixture = Fixture()
        fixture.ncm.receiveFailure = IOException("receive failed")
        val callbackClosed = CountDownLatch(1)
        lateinit var bridge: Ipv6NcmBridge
        bridge = fixture.bridge(error = {
            fixture.errors += it
            bridge.close()
            callbackClosed.countDown()
        })
        try {
            bridge.start()
            assertTrue(callbackClosed.await(3, TimeUnit.SECONDS))
            assertEquals(1, fixture.errors.size)
            assertEquals(listOf("tun-closed", "ncm-closed"), fixture.events.toList())
        } finally {
            bridge.close()
        }
    }

    private class Fixture {
        val events = CopyOnWriteArrayList<String>()
        val ncm = FakeNcm(events)
        val tun = FakeTun(events)
        val errors = CopyOnWriteArrayList<Throwable>()

        fun bridge(
            error: (Throwable) -> Unit = { errors += it },
        ) = Ipv6NcmBridge(ncm, tun, HOST_MAC, error)

        fun forwardBothDirections() {
            val ipv6 = packet()
            ncm.packets.offer(EthernetIpv6Codec.build(PEER_MAC, HOST_MAC, ipv6))
            assertArrayEquals(ipv6, tun.written.poll(2, TimeUnit.SECONDS))
            tun.packets.offer(ipv6)
            val multicast = requireNotNull(EthernetIpv6Codec.multicastDestinationMac(ipv6))
            assertArrayEquals(EthernetIpv6Codec.build(HOST_MAC, multicast, ipv6),
                ncm.written.poll(2, TimeUnit.SECONDS))
        }
    }

    private class FakeNcm(private val events: MutableList<String>) : Ipv6NcmTransport {
        val packets = LinkedBlockingQueue<ByteArray>()
        val written = LinkedBlockingQueue<ByteArray>()
        val isClosed = AtomicBoolean()
        val closes = AtomicInteger()
        var onSend: () -> Unit = {}
        var receiveFailure: IOException? = null
        var closeFailure: IOException? = null

        override fun recv(timeoutMillis: Long): ByteArray? {
            receiveFailure?.let { throw it }
            if (isClosed.get()) return null
            return packets.poll(minOf(timeoutMillis, 100), TimeUnit.MILLISECONDS)
        }

        override fun send(frame: ByteArray, timeoutMillis: Int) {
            onSend()
            written.offer(frame.copyOf())
        }

        override fun close() {
            closes.incrementAndGet()
            isClosed.set(true)
            events += "ncm-closed"
            packets.offer(ByteArray(0))
            closeFailure?.let { throw it }
        }
    }

    private class FakeTun(private val events: MutableList<String>) : Ipv6Tun {
        val packets = LinkedBlockingQueue<ByteArray>()
        val written = LinkedBlockingQueue<ByteArray>()
        val closed = CountDownLatch(1)
        val closes = AtomicInteger()
        var closeFailure: IOException? = null

        override fun input(): InputStream = object : InputStream() {
            override fun read(): Int = error("Expected a packet read")

            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                val packet = packets.take()
                if (closed.count == 0L) return -1
                check(packet.size <= length)
                packet.copyInto(bytes, offset)
                return packet.size
            }
        }

        override fun output(): OutputStream = object : OutputStream() {
            override fun write(value: Int) = error("Expected a packet write")

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                written.offer(bytes.copyOfRange(offset, offset + length))
            }
        }

        override fun close() {
            closes.incrementAndGet()
            events += "tun-closed"
            closed.countDown()
            packets.offer(ByteArray(0))
            closeFailure?.let { throw it }
        }
    }

    private companion object {
        val HOST_MAC = byteArrayOf(2, 0, 0, 0, 0, 1)
        val PEER_MAC = byteArrayOf(2, 0, 0, 0, 0, 2)

        fun packet(): ByteArray = ByteArray(40).apply {
            this[0] = 0x60
            this[24] = 0xff.toByte()
            this[25] = 2
            this[39] = 2
        }
    }
}
