package com.shilapi.xcertplay.media

/**
 * Adapts the display delay to the recent decoder release-time distribution.
 */
internal class PacingDelay(
    initialNanos: Long,
    private val minNanos: Long = 30_000_000L,
    private val maxNanos: Long = 200_000_000L,
    window: Int = 120,
    private val percentile: Int = 90,
    private val refreshEvery: Int = 15,
    private val marginNanos: Long = 20_000_000L,
    private val risePerFrame: Long = 1_000_000L,
    private val fallPerFrame: Long = 500_000L,
) {
    private val requiredDelays = LongArray(window.coerceAtLeast(1))
    private var sampleCount = 0
    private var sampleIndex = 0
    private var frames = 0

    var nanos: Long = initialNanos.coerceIn(minNanos, maxNanos)
        private set
    private var goalNanos = nanos

    init {
        require(percentile in 0..100) { "percentile must be between 0 and 100" }
        require(refreshEvery > 0) { "refreshEvery must be positive" }
    }

    fun onFrame(requiredNanos: Long) {
        requiredDelays[sampleIndex] = requiredNanos.coerceIn(0L, maxNanos)
        sampleIndex = (sampleIndex + 1) % requiredDelays.size
        if (sampleCount < requiredDelays.size) sampleCount++

        if (++frames % refreshEvery == 0) {
            val sorted = requiredDelays.copyOf(sampleCount).also { it.sort() }
            goalNanos =
                (sorted[(sampleCount - 1) * percentile / 100] + marginNanos)
                    .coerceIn(minNanos, maxNanos)
        }
        nanos += (goalNanos - nanos).coerceIn(-fallPerFrame, risePerFrame)
    }
}
