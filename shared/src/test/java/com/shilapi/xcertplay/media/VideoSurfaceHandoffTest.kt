package com.shilapi.xcertplay.media

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSurfaceHandoffTest {
    private val second = 1_000_000_000L

    @Test fun waitsUntilWorkerConfirmsTheDetach() {
        val request = SurfaceDetachRequest(Any())
        thread {
            Thread.sleep(100)
            request.complete(SurfaceDetachOutcome.RELEASED)
        }

        assertTrue(request.await(2 * second, workerAlive = { true }))
        assertEquals(SurfaceDetachOutcome.RELEASED, request.outcome)
    }

    @Test fun interruptDoesNotReturnBeforeWorkerConfirmation() {
        val request = SurfaceDetachRequest(Any())
        val started = CountDownLatch(1)
        var confirmed = false
        var interruptedAfter = false
        val waiter = thread {
            started.countDown()
            confirmed = request.await(5 * second, workerAlive = { true })
            interruptedAfter = Thread.currentThread().isInterrupted
        }
        started.await()
        Thread.sleep(50)
        waiter.interrupt()
        Thread.sleep(150)
        assertTrue(waiter.isAlive)
        request.complete(SurfaceDetachOutcome.RELEASED)
        waiter.join(2_000)
        assertTrue(confirmed)
        assertTrue(interruptedAfter)
    }

    @Test fun workerExitCountsAsAConfirmedDetach() {
        val alive = AtomicBoolean(true)
        val request = SurfaceDetachRequest(Any())
        thread {
            Thread.sleep(100)
            alive.set(false)
        }

        assertTrue(request.await(5 * second, workerAlive = alive::get))
        assertNull(request.outcome)
    }

    @Test fun timeoutIsReported() {
        val request = SurfaceDetachRequest(Any())
        val started = System.nanoTime()

        assertFalse(request.await(second / 5, workerAlive = { true }))
        assertTrue(System.nanoTime() - started >= second / 5)
    }

    @Test fun detachDecisionUsesTheSurfaceActuallyOwnedByTheWorker() {
        val leaving = Any()
        assertEquals(
            SurfaceDetachOutcome.RELEASED,
            surfaceDetachOutcome(leaving, leaving),
        )
        assertEquals(
            SurfaceDetachOutcome.NOT_RENDERING,
            surfaceDetachOutcome(Any(), leaving),
        )
        assertEquals(
            SurfaceDetachOutcome.NOT_RENDERING,
            surfaceDetachOutcome(null, leaving),
        )
    }

    @Test fun queueDrainPreservesSurfaceWorkForShutdownCompletion() {
        val queue = VideoDecodeQueue(maxFrames = 1)
        val surfaceChange = VideoJob.SurfaceChanged(null)
        val detach = VideoJob.DetachSurface(SurfaceDetachRequest(Any()))
        queue.offer(surfaceChange)
        queue.offer(VideoJob.Frame(byteArrayOf(1)))
        queue.offer(detach)
        queue.offer(VideoJob.Frame(byteArrayOf(2)))

        val pending = queue.drain()
        assertEquals(
            listOf(surfaceChange, detach),
            pending.filter { it !is VideoJob.Frame && it !is VideoJob.Resync },
        )
        assertTrue(queue.drain().isEmpty())
        assertNull(queue.poll(0))
    }

    @Test fun shutdownDrainWakesAWaitingSurfaceOwner() {
        val request = SurfaceDetachRequest(Any())
        val queue = VideoDecodeQueue()
        queue.offer(VideoJob.DetachSurface(request))
        val woke = CountDownLatch(1)
        thread {
            if (request.await(5 * second, workerAlive = { true })) woke.countDown()
        }

        queue.drain().forEach { job ->
            (job as? VideoJob.DetachSurface)?.request?.complete(
                SurfaceDetachOutcome.RELEASED,
            )
        }

        assertTrue(woke.await(2, TimeUnit.SECONDS))
        assertEquals(SurfaceDetachOutcome.RELEASED, request.outcome)
    }
}
