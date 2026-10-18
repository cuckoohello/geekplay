package com.geekplay.media

import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchDispatchMetricsTest {
    @Test
    fun reportsAndResetsOneWindowOfTouchDispatchCounters() {
        val now = AtomicLong(0)
        val metrics = TouchDispatchMetrics(
            nanoTime = now::get,
            intervalNanos = 100,
        )

        metrics.recordSubmitted(wasCoalesced = false, boundary = true)
        metrics.recordSubmitted(wasCoalesced = true, boundary = false)
        metrics.recordSubmitted(wasCoalesced = true, boundary = false)
        metrics.recordDispatched(queueLatencyNs = 2_000_000)
        metrics.recordDispatched(queueLatencyNs = 4_000_000)
        metrics.recordDropped()
        assertNull(metrics.snapshotIfDue())

        now.set(100)
        assertEquals(
            TouchDispatchMetricsSnapshot(
                submitted = 3,
                coalesced = 2,
                dispatched = 2,
                dropped = 1,
                boundaries = 1,
                averageQueueLatencyUs = 3_000,
                maxQueueLatencyUs = 4_000,
            ),
            metrics.snapshotIfDue(),
        )
        now.set(200)
        assertEquals(
            TouchDispatchMetricsSnapshot(0, 0, 0, 0, 0, 0, 0),
            metrics.snapshotIfDue(),
        )
    }
}
