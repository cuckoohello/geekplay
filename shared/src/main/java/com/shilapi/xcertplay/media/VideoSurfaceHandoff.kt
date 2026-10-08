package com.shilapi.xcertplay.media

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Waits until the decoder worker no longer renders to a Surface that its owner is about to destroy.
 */
internal class SurfaceDetachRequest(val surface: Any) {
    private val done = CountDownLatch(1)

    @Volatile
    var outcome: SurfaceDetachOutcome? = null
        private set

    fun complete(result: SurfaceDetachOutcome) {
        if (outcome == null) outcome = result
        done.countDown()
    }

    fun await(
        timeoutNanos: Long,
        workerAlive: () -> Boolean,
        nanoTime: () -> Long = System::nanoTime,
    ): Boolean {
        val deadlineNanos = nanoTime() + timeoutNanos
        var interrupted = false
        try {
            while (true) {
                if (done.count == 0L || !workerAlive()) return true
                val remainingNanos = deadlineNanos - nanoTime()
                if (remainingNanos <= 0L) return false
                try {
                    if (
                        done.await(
                            minOf(remainingNanos, WORKER_CHECK_INTERVAL_NS),
                            TimeUnit.NANOSECONDS,
                        )
                    ) {
                        return true
                    }
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private companion object {
        const val WORKER_CHECK_INTERVAL_NS = 50_000_000L
    }
}

internal enum class SurfaceDetachOutcome {
    NOT_RENDERING,
    RELEASED,
}

internal fun surfaceDetachOutcome(
    currentSurface: Any?,
    leavingSurface: Any,
): SurfaceDetachOutcome =
    if (currentSurface === leavingSurface) {
        SurfaceDetachOutcome.RELEASED
    } else {
        SurfaceDetachOutcome.NOT_RENDERING
    }
