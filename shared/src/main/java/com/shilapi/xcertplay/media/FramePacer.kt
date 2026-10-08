package com.shilapi.xcertplay.media

/**
 * Maps the sender's frame clock onto [System.nanoTime] using a low percentile of recent transit times.
 */
internal class FramePacer(
    window: Int = 240,
    private val percentile: Int = 5,
    private val refreshEvery: Int = 30,
    private val slewPerSecond: Double = 0.002,
    private val resetNanos: Long = 500_000_000L,
    private val maxEarlyNanos: Long = 100_000_000L,
) {
    private val residuals = LongArray(window.coerceAtLeast(1))
    private var residualCount = 0
    private var residualIndex = 0
    private var frames = 0
    private var candidate = 0L
    private var offset = Long.MIN_VALUE
    private var lastArrivalNanos = 0L

    init {
        require(percentile in 0..100) { "percentile must be between 0 and 100" }
        require(refreshEvery > 0) { "refreshEvery must be positive" }
    }

    /**
     * Returns the sender frame time mapped to the local monotonic clock, or zero for an implausible map.
     */
    fun localTime(senderNanos: Long, arrivalNanos: Long): Long {
        residuals[residualIndex] = arrivalNanos - senderNanos
        residualIndex = (residualIndex + 1) % residuals.size
        if (residualCount < residuals.size) residualCount++

        val warmingUp = frames < refreshEvery
        if (warmingUp || frames % refreshEvery == 0) {
            val sorted = residuals.copyOf(residualCount).also { it.sort() }
            candidate = sorted[(sorted.size - 1) * percentile / 100]
        }
        frames++

        if (
            offset == Long.MIN_VALUE ||
            warmingUp ||
            candidate - offset > resetNanos ||
            offset - candidate > maxEarlyNanos
        ) {
            offset = candidate
        } else {
            val step =
                ((arrivalNanos - lastArrivalNanos).coerceAtLeast(0L) * slewPerSecond).toLong()
            offset += (candidate - offset).coerceIn(-step, step)
        }
        lastArrivalNanos = arrivalNanos

        val localTime = senderNanos + offset
        return if (localTime - arrivalNanos in -ONE_SECOND_NS..maxEarlyNanos) {
            localTime
        } else {
            0L
        }
    }

    private companion object {
        const val ONE_SECOND_NS = 1_000_000_000L
    }
}
