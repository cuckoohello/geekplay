package com.geekplay.media

import kotlin.math.pow

/**
 * Parsed duckAudio/unduckAudio params.
 *
 * The iPhone sends the music level in decibels (`volume`, e.g. -13.98) and the ramp length in
 * milliseconds (`durationMs`). Missing or nonsensical values take the defaults.
 */
data class AudioDuckRequest(
    val level: Float,
    val rampMillis: Long,
) {
    companion object {
        fun duck(params: Map<String, Any?>): AudioDuckRequest {
            val level = (params["volume"] as? Number)?.toDouble()
                ?.takeIf { it.isFinite() && it <= 0.0 }
                ?.let(::decibelGain)
                ?: MediaDucking.DEFAULT_LEVEL
            return AudioDuckRequest(level, rampMillis(params))
        }

        fun unduck(params: Map<String, Any?>): AudioDuckRequest =
            AudioDuckRequest(1f, rampMillis(params))

        private fun rampMillis(params: Map<String, Any?>): Long =
            (params["durationMs"] as? Number)?.toDouble()
                ?.takeIf { it.isFinite() && it >= 0.0 }
                ?.toLong()
                ?.coerceIn(MediaDucking.MIN_RAMP_MILLIS, MediaDucking.MAX_RAMP_MILLIS)
                ?: MediaDucking.DEFAULT_RAMP_MILLIS
    }
}

/** The linear gain of a level in decibels: -6 is about a half, -20 a tenth. */
internal fun decibelGain(decibels: Double): Float =
    10.0.pow(decibels / 20.0).toFloat()

/**
 * Media-stream gain under duckAudio/unduckAudio.
 *
 * Each command starts a straight ramp from the current gain to the requested level (or back to
 * 1). A duck with no unduck returns to full volume after [TIMEOUT_NS], and a media stream that
 * starts or stops resets to full volume so music never starts ducked.
 */
class MediaDucking(private val log: (String) -> Unit = {}) {
    private var from = 1f
    private var to = 1f
    private var rampStartNs = 0L
    private var rampNs = 0L
    private var deadlineNs = NO_DEADLINE

    val ducked: Boolean
        @Synchronized get() = to < 1f

    @Synchronized
    fun duck(request: AudioDuckRequest, nowNs: Long) {
        rampTo(request.level, request.rampMillis * NANOS_PER_MILLISECOND, nowNs)
        deadlineNs = nowNs + TIMEOUT_NS
    }

    @Synchronized
    fun unduck(request: AudioDuckRequest, nowNs: Long) {
        rampTo(1f, request.rampMillis * NANOS_PER_MILLISECOND, nowNs)
        deadlineNs = NO_DEADLINE
    }

    /** Full volume at once, cutting any ramp short; true when a duck was in force. */
    @Synchronized
    fun reset(): Boolean {
        val was = ducked
        from = 1f
        to = 1f
        deadlineNs = NO_DEADLINE
        return was
    }

    /** The gain at [nowNs]; a writer reads it for both ends of a block. */
    @Synchronized
    fun gain(nowNs: Long): Float {
        if (deadlineNs != NO_DEADLINE && nowNs >= deadlineNs) {
            log("audio media: no unduckAudio ${TIMEOUT_NS / NANOS_PER_SECOND} s after duckAudio; back to full volume")
            unduck(AudioDuckRequest(1f, DEFAULT_RAMP_MILLIS), deadlineNs)
        }
        return valueAt(nowNs)
    }

    private fun rampTo(target: Float, durationNs: Long, nowNs: Long) {
        from = valueAt(nowNs)
        to = target
        rampStartNs = nowNs
        rampNs = durationNs
    }

    private fun valueAt(nowNs: Long): Float {
        val elapsed = nowNs - rampStartNs
        return when {
            elapsed <= 0L -> from
            elapsed >= rampNs -> to
            else -> from + (to - from) * elapsed / rampNs
        }
    }

    companion object {
        /** Apple's own -14 dB: audible under a prompt without covering it. */
        const val DEFAULT_DECIBELS = -14
        val DEFAULT_LEVEL: Float = decibelGain(DEFAULT_DECIBELS.toDouble())
        const val DEFAULT_RAMP_MILLIS = 250L
        const val MIN_RAMP_MILLIS = 20L
        const val MAX_RAMP_MILLIS = 2_000L
        const val TIMEOUT_NS = 30_000_000_000L
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val NO_DEADLINE = Long.MIN_VALUE
    }
}
