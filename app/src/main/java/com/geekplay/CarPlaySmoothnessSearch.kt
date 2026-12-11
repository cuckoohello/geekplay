package com.geekplay

import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.configuration.VideoFrameRate
import com.geekplay.media.VideoCodec
import com.geekplay.media.VideoSmoothnessSample

internal data class SmoothnessMode(
    val codec: VideoCodec,
    val fps: Int,
    val scaleTenths: Int = VideoResolutionScale.DEFAULT_TENTHS,
)

internal enum class SmoothnessOutcome { STABLE, OVERLOADED, UNVERIFIED, DECODER_FAILED, CODEC_NOT_SELECTED }

internal class CarPlaySmoothnessSearch(
    maxFps: Int,
    startScaleTenths: Int = VideoResolutionScale.DEFAULT_TENTHS,
) {
    private val step = VideoFrameRate.STEP
    private val min = VideoFrameRate.MIN
    private val max = (maxFps / step * step).coerceIn(VideoFrameRate.DEFAULT, VideoFrameRate.MAX)
    private var low = BASE_FPS
    private var high = max
    private var resolvingResolution = true
    private var triedAvcAtTier = false
    private var hevcUsable = true
    var candidate: SmoothnessMode? = SmoothnessMode(
        VideoCodec.H265,
        BASE_FPS,
        VideoResolutionScale.snap(startScaleTenths),
    )
        private set
    var best: SmoothnessMode? = null
        private set

    fun report(result: SmoothnessOutcome) {
        val current = checkNotNull(candidate)
        if (resolvingResolution) {
            resolveResolution(current, result)
            return
        }
        when (result) {
            SmoothnessOutcome.STABLE -> {
                best = current
                low = current.fps + step
            }
            SmoothnessOutcome.OVERLOADED -> high = current.fps - step
            SmoothnessOutcome.DECODER_FAILED, SmoothnessOutcome.CODEC_NOT_SELECTED ->
                high = low - step
            SmoothnessOutcome.UNVERIFIED -> {
                candidate = null
                return
            }
        }
        candidate = when {
            low <= high -> SmoothnessMode(current.codec, midpoint(), current.scaleTenths)
            current.codec == VideoCodec.H265 -> startAvc(current.scaleTenths)
            else -> null
        }
    }

    /**
     * Keeps the requested 30 FPS baseline while stepping the resolution down. Only when the
     * lowest tier cannot sustain 30 FPS does the search start reducing the frame rate.
     */
    private fun resolveResolution(current: SmoothnessMode, result: SmoothnessOutcome) {
        when (result) {
            SmoothnessOutcome.STABLE -> {
                best = current
                resolvingResolution = false
                low = current.fps + step
                high = max
                candidate = if (low <= high) {
                    SmoothnessMode(current.codec, midpoint(), current.scaleTenths)
                } else {
                    startAvc(current.scaleTenths)
                }
            }
            SmoothnessOutcome.OVERLOADED -> {
                when {
                    current.codec == VideoCodec.H265 && !triedAvcAtTier -> {
                        triedAvcAtTier = true
                        low = BASE_FPS
                        high = max
                        candidate = current.copy(codec = VideoCodec.H264, fps = BASE_FPS)
                    }
                    current.scaleTenths > VideoResolutionScale.MIN_TENTHS -> {
                        triedAvcAtTier = false
                        low = BASE_FPS
                        high = max
                        candidate = current.copy(
                            codec = if (hevcUsable) VideoCodec.H265 else VideoCodec.H264,
                            fps = BASE_FPS,
                            scaleTenths = lowerTier(current.scaleTenths),
                        )
                    }
                    else -> {
                        resolvingResolution = false
                        low = min
                        high = BASE_FPS - step
                        candidate = current.copy(fps = midpoint())
                    }
                }
            }
            SmoothnessOutcome.DECODER_FAILED, SmoothnessOutcome.CODEC_NOT_SELECTED -> {
                if (current.codec == VideoCodec.H265) {
                    hevcUsable = false
                    triedAvcAtTier = true
                    low = BASE_FPS
                    high = max
                    candidate = current.copy(codec = VideoCodec.H264, fps = BASE_FPS)
                } else {
                    candidate = null
                }
            }
            SmoothnessOutcome.UNVERIFIED -> candidate = null
        }
    }

    private fun startAvc(scaleTenths: Int): SmoothnessMode? {
        if (best?.fps == max) return null
        low = best?.let { it.fps + step } ?: BASE_FPS
        high = max
        return SmoothnessMode(
            VideoCodec.H264,
            if (best == null) BASE_FPS else low,
            scaleTenths,
        )
    }

    private fun lowerTier(tenths: Int): Int =
        VideoResolutionScale.STEPS_TENTHS.firstOrNull { it < tenths }
            ?: VideoResolutionScale.MIN_TENTHS

    private fun midpoint(): Int = low + ((high - low) / step / 2) * step

    private companion object {
        const val BASE_FPS = 30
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
