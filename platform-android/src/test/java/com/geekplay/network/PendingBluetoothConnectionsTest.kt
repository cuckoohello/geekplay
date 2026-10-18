package com.geekplay.network

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class PendingBluetoothConnectionsTest {
    @Test(timeout = 3_000)
    fun closingAdapterAbortsPendingConnectAndDisallowsTransfer() {
        val pending = PendingBluetoothConnections()
        val entered = CountDownLatch(1)
        val socketClosed = CountDownLatch(1)
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val socket = Closeable { socketClosed.countDown() }
        pending.register(socket)
        val caller = Thread {
            try {
                connectBluetoothSocket(
                    connect = {
                        entered.countDown()
                        socketClosed.await()
                        throw IOException("Socket closed")
                    },
                    close = socket::close,
                    address = "test",
                )
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.countDown()
            }
        }
        caller.start()
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            pending.close()
            assertTrue(done.await(1, TimeUnit.SECONDS))
            assertTrue(failure.get() is IOException)
            assertThrows(IOException::class.java) { pending.transfer(socket) }
            assertThrows(IOException::class.java) { pending.register(socket) }
        } finally {
            socket.close()
            caller.join()
        }
    }

    @Test
    fun completedTransferLeavesSocketWithCallerAndCloseIsIdempotent() {
        val pending = PendingBluetoothConnections()
        val closes = AtomicInteger()
        val socket = Closeable { closes.incrementAndGet() }
        pending.register(socket)
        pending.transfer(socket)
        pending.close()
        pending.close()
        assertEquals(0, closes.get())
        socket.close()
        assertEquals(1, closes.get())
    }

    @Test(timeout = 3_000)
    fun interruptedCallerWaitsForConnectThreadToExitBeforeReturning() {
        val entered = CountDownLatch(1)
        val socketClosed = CountDownLatch(1)
        val allowExit = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        val caller = Thread {
            try {
                connectBluetoothSocket(
                    connect = {
                        entered.countDown()
                        socketClosed.await()
                        allowExit.await()
                        throw IOException("Socket closed")
                    },
                    close = { socketClosed.countDown() },
                    address = "test",
                )
            } catch (error: Throwable) {
                failure.set(error)
                assertTrue(Thread.currentThread().isInterrupted)
            } finally {
                returned.countDown()
            }
        }
        caller.start()
        try {
            assertTrue(entered.await(1, TimeUnit.SECONDS))
            caller.interrupt()
            assertTrue(socketClosed.await(1, TimeUnit.SECONDS))
            assertFalse(returned.await(50, TimeUnit.MILLISECONDS))
            allowExit.countDown()
            assertTrue(returned.await(1, TimeUnit.SECONDS))
            assertTrue(failure.get() is IOException)
        } finally {
            socketClosed.countDown()
            allowExit.countDown()
            caller.join()
        }
    }
}
