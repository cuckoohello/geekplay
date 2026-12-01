package com.geekplay.media

/**
 * Sizing rules for a protocol-normalized main-media AudioTrack.
 *
 * [sanitizeDurationMs] keeps the configured buffer duration between [MIN_DURATION_MS] and
 * [MAX_DURATION_MS] on a [STEP_DURATION_MS] grid, so the settings slider, the persisted value and
 * the real track capacity always agree.
 */
object MainMediaAudioBuffer {
    /** Shortest buffered duration the settings slider offers. */
    const val MIN_DURATION_MS = 100

    /** Longest buffered duration the settings slider offers. */
    const val MAX_DURATION_MS = 1_000

    /** Slider granularity of the buffered duration. */
    const val STEP_DURATION_MS = 100

    /** Stable default for variable wireless delivery while retaining bounded latency. */
    const val DEFAULT_DURATION_MS = 300

    private const val HEADROOM_MS = 400
    private const val BYTES_PER_PCM_16_SAMPLE = 2L
    private const val MILLIS_PER_SECOND = 1_000L
    data class Plan(
        val trackBufferBytes: Int,
        val startBytes: Int,
    )

    /** Clamps [durationMs] into range and snaps it to the nearest [STEP_DURATION_MS] multiple. */
    fun sanitizeDurationMs(durationMs: Int): Int {
        val clamped = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        val steps = (clamped - MIN_DURATION_MS + STEP_DURATION_MS / 2) / STEP_DURATION_MS
        return MIN_DURATION_MS + steps * STEP_DURATION_MS
    }

    /**
     * Capacity in bytes for [durationMs] of 16-bit PCM at [sampleRate] and [channelCount].
     *
     * The system minimum reported by AudioTrack stays the lower bound, and the result never
     * exceeds [Int.MAX_VALUE] so it can be handed to the AudioTrack builder directly.
     */
    fun bufferSizeBytes(
        durationMs: Int,
        sampleRate: Int,
        channelCount: Int,
        minBufferBytes: Int,
    ): Int = pcmBytes(
        durationMs = sanitizeDurationMs(durationMs),
        sampleRate = sampleRate,
        channelCount = channelCount,
        minBufferBytes = minBufferBytes,
    )

    fun plan(
        isMainMedia: Boolean,
        durationMs: Int,
        sampleRate: Int,
        channelCount: Int,
        minBufferBytes: Int,
    ): Plan {
        require(sampleRate > 0)
        require(channelCount > 0)
        require(minBufferBytes > 0)
        val lowLatency = Plan(
            trackBufferBytes = (minBufferBytes.toLong() * 4)
                .coerceIn(16 * 1024L, Int.MAX_VALUE.toLong())
                .toInt(),
            startBytes = maxOf(minBufferBytes, 4 * 1024),
        )
        if (!isMainMedia) return lowLatency
        val duration = sanitizeDurationMs(durationMs)
        return Plan(
            trackBufferBytes = maxOf(
                lowLatency.trackBufferBytes,
                pcmBytes(
                    durationMs = duration + HEADROOM_MS,
                    sampleRate = sampleRate,
                    channelCount = channelCount,
                    minBufferBytes = minBufferBytes,
                ),
            ),
            startBytes = maxOf(
                lowLatency.startBytes,
                bufferSizeBytes(duration, sampleRate, channelCount, minBufferBytes),
            ),
        )
    }

    /** Leave room for a final prebuffer write if a device grants less capacity than requested. */
    fun startBytesFor(
        planned: Int,
        actualCapacity: Int,
        chunkBytes: Int,
        frameBytes: Int,
    ): Int {
        if (actualCapacity <= 0) return planned
        return minOf(
            planned,
            maxOf(frameBytes, actualCapacity - chunkBytes),
            actualCapacity,
        )
    }

    private fun pcmBytes(
        durationMs: Int,
        sampleRate: Int,
        channelCount: Int,
        minBufferBytes: Int,
    ): Int {
        require(sampleRate > 0)
        require(channelCount > 0)
        require(minBufferBytes > 0)
        val capacity = sampleRate.toLong() * channelCount * BYTES_PER_PCM_16_SAMPLE *
            durationMs / MILLIS_PER_SECOND
        return maxOf(minBufferBytes.toLong(), capacity)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    }
}

/** Unsigned AudioTrack counters can wrap; small vendor regressions must not invent a wrap. */
class PlaybackHeadPosition {
    private var previous = 0L
    private var wraps = 0L
    private var highest = 0L

    fun update(value: Long): Long {
        val raw = value and 0xffff_ffffL
        if (raw < previous && previous - raw > 0x8000_0000L) wraps++
        previous = raw
        highest = maxOf(highest, wraps * 0x1_0000_0000L + raw)
        return highest
    }
}

/** Monotonic playback accounting continues across a pause; queued PCM is never flushed. */
class AudioBufferProgress(private val frameBytes: Int) {
    private var writtenBytes = 0L
    private val playbackHead = PlaybackHeadPosition()

    fun written(bytes: Int) {
        if (bytes > 0) writtenBytes += bytes
    }

    fun queuedBytes(rawHead: Int): Long =
        (writtenBytes - playbackHead.update(rawHead.toLong()) * frameBytes).coerceAtLeast(0)

    fun shouldRebuffer(
        isMainMedia: Boolean,
        playing: Boolean,
        underrunSinceStart: Boolean,
        compressedQueueEmpty: Boolean,
        rawHead: Int,
    ): Boolean = isMainMedia &&
        playing &&
        underrunSinceStart &&
        compressedQueueEmpty &&
        queuedBytes(rawHead) == 0L
}

/** Serializes packet admission with retain/resume/close lifecycle transitions. */
class AudioRetentionGate {
    private var started = false
    private var running = true
    private var retentionRequested = false
    private var retentionApplied = false

    /** Returns true only when the worker must be started for the first time. */
    @Synchronized
    fun startOrResume(): Boolean {
        retentionRequested = false
        if (started) return false
        started = true
        return true
    }

    @Synchronized
    fun requestRetention(enabled: Boolean) {
        if (started && enabled) retentionRequested = true
    }

    @Synchronized
    fun admit(enqueue: () -> Boolean): Boolean =
        started && running && !retentionRequested && enqueue()

    /**
     * Returns the new retention state, or null when no transition is pending.
     * [clearAcceptedPackets] runs under the admission lock.
     */
    @Synchronized
    fun applyTransition(clearAcceptedPackets: () -> Unit): Boolean? {
        if (retentionRequested == retentionApplied) return null
        retentionApplied = retentionRequested
        if (retentionApplied) clearAcceptedPackets()
        return retentionApplied
    }

    @Synchronized
    fun close() {
        running = false
        retentionRequested = true
    }

    @Synchronized
    fun shouldReportQueueFull(): Boolean =
        started && running && !retentionRequested
}
