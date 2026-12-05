package com.geekplay

import com.geekplay.configuration.ProjectionPerformanceSettings as Performance
import com.geekplay.media.VideoCodec
import com.geekplay.media.VideoSmoothnessSample

internal data class SmoothnessMode(val codec: VideoCodec, val fps: Int)

internal enum class SmoothnessOutcome { STABLE, OVERLOADED, UNVERIFIED, DECODER_FAILED, CODEC_NOT_SELECTED }

internal class CarPlaySmoothnessSearch(maxFps: Int) {
    private val step = Performance.TARGET_VIDEO_FRAME_RATE_STEP
    private val min = Performance.MIN_TARGET_VIDEO_FRAME_RATE
    private val max = (maxFps / step * step).coerceIn(30, Performance.MAX_TARGET_VIDEO_FRAME_RATE)
    private var low = min
    private var high = max
    var candidate: SmoothnessMode? = SmoothnessMode(VideoCodec.H265, 30)
        private set
    var best: SmoothnessMode? = null
        private set

    fun report(result: SmoothnessOutcome) {
        val current = checkNotNull(candidate)
        when (result) {
            SmoothnessOutcome.STABLE -> {
                best = current
                low = current.fps + step
            }
            SmoothnessOutcome.OVERLOADED -> high = current.fps - step
            SmoothnessOutcome.DECODER_FAILED, SmoothnessOutcome.CODEC_NOT_SELECTED -> high = low - step
            SmoothnessOutcome.UNVERIFIED -> {
                candidate = null
                return
            }
        }
        candidate = when {
            low <= high -> SmoothnessMode(current.codec, low + ((high - low) / step / 2) * step)
            current.codec == VideoCodec.H265 -> startAvc()
            else -> null
        }
    }

    private fun startAvc(): SmoothnessMode? {
        if (best?.fps == max) return null
        low = best?.let { it.fps + step } ?: min
        high = max
        return SmoothnessMode(VideoCodec.H264, if (best == null) 30 else low)
    }
}

internal fun classifySmoothness(mode: SmoothnessMode, codec: VideoCodec?, sample: VideoSmoothnessSample): SmoothnessOutcome {
    if (codec != mode.codec || sample.durationNs <= 0 || sample.longestInputGapNs > 250_000_000L) {
        return SmoothnessOutcome.UNVERIFIED
    }
    val seconds = sample.durationNs / 1_000_000_000.0
    val expected = (mode.fps - 2.5) * seconds
    if (sample.inputFrames < expected) return SmoothnessOutcome.UNVERIFIED
    return if (sample.outputFrames >= expected && sample.outputStalls < 3) SmoothnessOutcome.STABLE
    else SmoothnessOutcome.OVERLOADED
}
