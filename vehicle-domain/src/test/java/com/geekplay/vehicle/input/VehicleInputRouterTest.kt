package com.geekplay.vehicle.input

import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleInputRouterTest {
    @Test
    fun dispatchesAcceptedInputInFifoOrder() {
        val executor = ManualExecutor()
        val received = mutableListOf<VehicleInput>()
        val router = VehicleInputRouter(capacity = 3, executor = executor)
        router.bind { input ->
            received += input
            true
        }

        assertTrue(router.submit(VehicleInput.MediaPrevious))
        assertTrue(router.submit(VehicleInput.MediaNext))
        assertTrue(router.submit(VehicleInput.MediaPlayPause))
        executor.runNext()

        assertEquals(
            listOf(
                VehicleInput.MediaPrevious,
                VehicleInput.MediaNext,
                VehicleInput.MediaPlayPause,
            ),
            received,
        )
    }

    @Test
    fun rejectsOverflowWithoutEvictingOlderInput() {
        val executor = ManualExecutor()
        val received = mutableListOf<VehicleInput>()
        val router = VehicleInputRouter(capacity = 2, executor = executor)
        router.bind { input ->
            received += input
            true
        }

        assertTrue(router.submit(VehicleInput.MediaPrevious))
        assertTrue(router.submit(VehicleInput.MediaNext))
        assertFalse(router.submit(VehicleInput.MediaPlayPause))
        executor.runNext()

        assertEquals(
            listOf(VehicleInput.MediaPrevious, VehicleInput.MediaNext),
            received,
        )
    }

    @Test
    fun closingSessionDropsQueuedInputBeforeReplacementBinds() {
        val executor = ManualExecutor()
        val firstReceived = mutableListOf<VehicleInput>()
        val secondReceived = mutableListOf<VehicleInput>()
        val router = VehicleInputRouter(capacity = 2, executor = executor)
        val first = router.bind { input ->
            firstReceived += input
            true
        }
        assertTrue(router.submit(VehicleInput.MediaPrevious))

        first.close()
        val second = router.bind { input ->
            secondReceived += input
            true
        }
        assertTrue(router.submit(VehicleInput.MediaNext))
        executor.runNext()

        assertTrue(firstReceived.isEmpty())
        assertEquals(listOf(VehicleInput.MediaNext), secondReceived)

        first.close()
        assertTrue(router.submit(VehicleInput.MediaPlayPause))
        executor.runNext()
        assertEquals(
            listOf(VehicleInput.MediaNext, VehicleInput.MediaPlayPause),
            secondReceived,
        )
        second.close()
    }

    @Test
    fun inactiveAndClosedRouterRejectInput() {
        val router = VehicleInputRouter(capacity = 1, executor = ManualExecutor())

        assertFalse(router.submit(VehicleInput.MediaNext))
        router.bind { true }.close()
        assertFalse(router.submit(VehicleInput.MediaNext))
        router.close()
        assertFalse(router.submit(VehicleInput.MediaNext))
    }

    @Test
    fun sinkFailureDoesNotStopLaterInput() {
        val executor = ManualExecutor()
        val received = mutableListOf<VehicleInput>()
        val router = VehicleInputRouter(capacity = 2, executor = executor)
        router.bind { input ->
            if (input == VehicleInput.MediaPrevious) error("expected")
            received += input
            true
        }

        assertTrue(router.submit(VehicleInput.MediaPrevious))
        assertTrue(router.submit(VehicleInput.MediaNext))
        executor.runNext()

        assertEquals(listOf(VehicleInput.MediaNext), received)
    }

    @Test
    fun concurrentProducersStillUseOneSerialConsumer() {
        val inputCount = 200
        val completed = CountDownLatch(inputCount)
        val inFlight = AtomicInteger()
        val maximumInFlight = AtomicInteger()
        val received = AtomicInteger()
        val router = VehicleInputRouter(capacity = inputCount)
        router.bind {
            val active = inFlight.incrementAndGet()
            maximumInFlight.accumulateAndGet(active, ::maxOf)
            try {
                received.incrementAndGet()
            } finally {
                inFlight.decrementAndGet()
                completed.countDown()
            }
            true
        }
        val producers = Executors.newFixedThreadPool(8)

        repeat(inputCount) { detent ->
            producers.execute {
                assertTrue(router.submit(VehicleInput.Rotary(detent + 1)))
            }
        }
        producers.shutdown()

        assertTrue(producers.awaitTermination(5, TimeUnit.SECONDS))
        assertTrue(completed.await(5, TimeUnit.SECONDS))
        assertEquals(inputCount, received.get())
        assertEquals(1, maximumInFlight.get())
        router.close()
    }

    private class ManualExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runNext() {
            tasks.removeFirst().run()
        }
    }
}
