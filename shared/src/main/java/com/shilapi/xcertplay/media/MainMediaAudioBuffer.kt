package com.shilapi.xcertplay.media

/** Main-media prebuffer duration; telephone, Siri and guidance keep their existing latency. */
object MainMediaAudioBuffer {
    const val MIN_DURATION_MS = 100
    const val MAX_DURATION_MS = 1_000
    const val STEP_DURATION_MS = 100
    const val DEFAULT_DURATION_MS = MIN_DURATION_MS
    private const val HEADROOM_MS = 200

    data class Plan(val trackBufferBytes: Int, val startBytes: Int)

    fun sanitizeDurationMs(durationMs: Int): Int {
        val clamped = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)
        return MIN_DURATION_MS +
            (clamped - MIN_DURATION_MS + STEP_DURATION_MS / 2) / STEP_DURATION_MS * STEP_DURATION_MS
    }

    fun isMainMedia(audioType: String, payloadType: Int): Boolean =
        audioType.equals("media", ignoreCase = true) && payloadType in listOf(100, 102)

    fun bufferSizeBytes(durationMs: Int, sampleRate: Int, channelCount: Int, minBufferBytes: Int): Int =
        pcmBytes(sanitizeDurationMs(durationMs), sampleRate, channelCount, minBufferBytes)

    fun plan(isMainMedia: Boolean, durationMs: Int, sampleRate: Int,
        channelCount: Int, minBufferBytes: Int): Plan {
        require(sampleRate > 0 && channelCount > 0 && minBufferBytes > 0)
        val lowLatency = Plan(
            (minBufferBytes.toLong() * 4).coerceIn(16 * 1024L, Int.MAX_VALUE.toLong()).toInt(),
            maxOf(minBufferBytes, 4 * 1024),
        )
        if (!isMainMedia) return lowLatency
        val duration = sanitizeDurationMs(durationMs)
        return Plan(
            maxOf(lowLatency.trackBufferBytes,
                pcmBytes(duration + HEADROOM_MS, sampleRate, channelCount, minBufferBytes)),
            maxOf(lowLatency.startBytes, bufferSizeBytes(duration, sampleRate, channelCount, minBufferBytes)),
        )
    }

    /** Leave room for a prebuffer write when the ROM grants less capacity than requested. */
    fun startBytesFor(planned: Int, actualCapacity: Int, chunkBytes: Int, frameBytes: Int): Int {
        if (actualCapacity <= 0) return planned
        return minOf(planned, maxOf(frameBytes, actualCapacity - chunkBytes), actualCapacity)
    }

    private fun pcmBytes(millis: Int, sampleRate: Int, channels: Int, minimum: Int): Int {
        require(sampleRate > 0 && channels > 0 && minimum > 0)
        val frameBytes = channels.toLong() * 2
        val frames = sampleRate.toLong() * millis / 1000
        val capacity = if (frames > Int.MAX_VALUE / frameBytes) Int.MAX_VALUE
            else (frames * frameBytes).toInt()
        return maxOf(minimum, capacity)
    }
}

/** Monotonic playback accounting continues across a pause; queued PCM is never flushed. */
internal class AudioBufferProgress(private val frameBytes: Int) {
    private var writtenBytes = 0L
    private val playbackHead = PlaybackHeadPosition()

    fun written(bytes: Int) { if (bytes > 0) writtenBytes += bytes }

    fun queuedBytes(rawHead: Int): Long =
        (writtenBytes - playbackHead.update(rawHead.toLong()) * frameBytes).coerceAtLeast(0)

    fun shouldRebuffer(isMainMedia: Boolean, playing: Boolean, underrunSinceStart: Boolean,
        compressedQueueEmpty: Boolean, rawHead: Int): Boolean =
        isMainMedia && playing && underrunSinceStart && compressedQueueEmpty && queuedBytes(rawHead) == 0L
}
