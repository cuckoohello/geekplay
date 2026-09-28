package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayIapRelayControllerTest {
    @Test
    fun acceptedTunnelBecomesReadyAndDrainsMessageIds() {
        val logs = LinkedBlockingQueue<String>()
        val session = FakeRelaySession(ready = true)
        val controller = AirPlayIapRelayController(
            onDebug = logs::offer,
            openSession = { session },
        )

        try {
            assertTrue(controller.accept(FakeStream()))
            assertTrue(logs.awaitMessage("transport-only monitor active"))

            session.messages.offer(0x4e0d)
            assertTrue(logs.awaitMessage("message=0x4e0d"))
            session.messages.offer(0x1234)
            assertFalse(logs.awaitMessage("message=0x1234", timeoutMillis = 200))
        } finally {
            controller.close()
        }

        assertTrue(session.closed.get())
    }

    @Test
    fun duplicateTunnelIsRejectedWhileFirstSessionIsNegotiating() {
        val readyGate = CountDownLatch(1)
        val session = FakeRelaySession(ready = true, readyGate = readyGate)
        val controller = AirPlayIapRelayController(
            onDebug = {},
            openSession = { session },
        )

        try {
            assertTrue(controller.accept(FakeStream()))
            assertFalse(controller.accept(FakeStream()))
        } finally {
            readyGate.countDown()
            controller.close()
        }
    }

    @Test
    fun closeReleasesActiveSessionAndRejectsNewTunnels() {
        val readyGate = CountDownLatch(1)
        val session = FakeRelaySession(ready = true, readyGate = readyGate)
        val controller = AirPlayIapRelayController(
            onDebug = {},
            openSession = { session },
        )

        assertTrue(controller.accept(FakeStream()))
        controller.close()

        assertTrue(session.closed.get())
        assertFalse(controller.accept(FakeStream()))
        readyGate.countDown()
    }

    private class FakeRelaySession(
        private val ready: Boolean,
        private val readyGate: CountDownLatch? = null,
    ) : AirPlayIapRelayController.RelaySession {
        val closed = AtomicBoolean(false)
        val messages = LinkedBlockingQueue<Int>()

        override val isClosed: Boolean get() = closed.get()

        override fun awaitReady(timeoutMillis: Long): Boolean {
            readyGate?.await(timeoutMillis, TimeUnit.MILLISECONDS)
            return ready && !closed.get()
        }

        override fun receiveMessageId(timeoutMillis: Long): Int? =
            messages.poll(timeoutMillis, TimeUnit.MILLISECONDS)

        override fun close() {
            closed.set(true)
        }
    }

    private class FakeStream : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = null
        override fun close() = Unit
    }

    private fun LinkedBlockingQueue<String>.awaitMessage(
        fragment: String,
        timeoutMillis: Long = 1_000L,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            val message = poll(50, TimeUnit.MILLISECONDS) ?: continue
            if (fragment in message) return true
        }
        return false
    }
}
