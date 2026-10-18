package com.geekplay.media

import java.util.concurrent.atomic.AtomicLong

data class TouchDispatchMetricsSnapshot(
    val submitted: Long,
    val coalesced: Long,
    val dispatched: Long,
    val dropped: Long,
    val boundaries: Long,
    val averageQueueLatencyUs: Long,
    val maxQueueLatencyUs: Long,
)

/** Low-frequency counters shared by protocol touch dispatchers. */
class TouchDispatchMetrics(
    private val nanoTime: () -> Long = System::nanoTime,
    private val intervalNanos: Long = DEFAULT_INTERVAL_NANOS,
) {
    private val submitted = AtomicLong()
    private val coalesced = AtomicLong()
    private val dispatched = AtomicLong()
    private val dropped = AtomicLong()
    private val boundaries = AtomicLong()
    private val queueLatencyUs = AtomicLong()
    private val maxQueueLatencyUs = AtomicLong()
    private val nextReportNanos = AtomicLong(nanoTime() + intervalNanos)

    init {
        require(intervalNanos > 0)
    }

    fun recordSubmitted(wasCoalesced: Boolean, boundary: Boolean) {
        submitted.incrementAndGet()
        if (wasCoalesced) coalesced.incrementAndGet()
        if (boundary) boundaries.incrementAndGet()
    }

    fun recordDispatched(queueLatencyNs: Long = 0L) {
        dispatched.incrementAndGet()
        val latencyUs = queueLatencyNs.coerceAtLeast(0L) / 1_000L
        queueLatencyUs.addAndGet(latencyUs)
        updateMax(maxQueueLatencyUs, latencyUs)
    }

    fun recordDropped() {
        dropped.incrementAndGet()
    }

    fun snapshotIfDue(): TouchDispatchMetricsSnapshot? {
        val now = nanoTime()
        val deadline = nextReportNanos.get()
        if (now < deadline ||
            !nextReportNanos.compareAndSet(deadline, now + intervalNanos)
        ) {
            return null
        }
        val dispatchedCount = dispatched.getAndSet(0)
        return TouchDispatchMetricsSnapshot(
            submitted = submitted.getAndSet(0),
            coalesced = coalesced.getAndSet(0),
            dispatched = dispatchedCount,
            dropped = dropped.getAndSet(0),
            boundaries = boundaries.getAndSet(0),
            averageQueueLatencyUs =
                if (dispatchedCount == 0L) 0L else queueLatencyUs.getAndSet(0) / dispatchedCount,
            maxQueueLatencyUs = maxQueueLatencyUs.getAndSet(0),
        )
    }

    private fun updateMax(target: AtomicLong, value: Long) {
        var current = target.get()
        while (value > current && !target.compareAndSet(current, value)) {
            current = target.get()
        }
    }

    private companion object {
        val DEFAULT_INTERVAL_NANOS: Long = 5_000_000_000L
    }
}
