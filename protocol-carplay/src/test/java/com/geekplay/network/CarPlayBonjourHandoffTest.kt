package com.geekplay.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayBonjourHandoffTest {
    @Test(timeout = 4_000)
    fun retiringLeavesTimeForPreparationButPublicationWaitsForClosure() {
        val handoff = CarPlayBonjourHandoff()
        val closing = CountDownLatch(1)
        val allowClose = CountDownLatch(1)
        val canPublish = CountDownLatch(1)
        val interruptPreserved = AtomicBoolean(false)
        handoff.retire {
            closing.countDown()
            allowClose.await()
        }
        try {
            assertTrue(closing.await(1, TimeUnit.SECONDS))
            val publisher = Thread {
                Thread.currentThread().interrupt()
                handoff.awaitClosed()
                interruptPreserved.set(Thread.currentThread().isInterrupted)
                canPublish.countDown()
            }.apply { isDaemon = true; start() }
            assertFalse(canPublish.await(100, TimeUnit.MILLISECONDS))
            allowClose.countDown()
            assertTrue(canPublish.await(1, TimeUnit.SECONDS))
            assertTrue(interruptPreserved.get())
            publisher.join()
        } finally {
            allowClose.countDown()
            handoff.awaitClosed()
        }
    }
}
