package com.geekplay

import com.geekplay.configuration.VideoFrameRate
import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.media.VideoSmoothnessSample

internal data class CarLifeSmoothnessMode(
    val fps: Int,
    val scaleTenths: Int,
)

/**
 * Keeps the requested 30 FPS baseline while stepping the resolution down. Only when the lowest
 * tier cannot sustain 30 FPS does the search start reducing the frame rate.
 */
internal class CarLifeSmoothnessSearch(
    maxFps: Int,
    startScaleTenths: Int,
) {
    private val step = VideoFrameRate.STEP
    private val min = VideoFrameRate.MIN
    private val max = (maxFps / step * step).coerceIn(VideoFrameRate.DEFAULT, VideoFrameRate.MAX)
    private var low = VideoFrameRate.DEFAULT
    private var high = max
    var candidate: CarLifeSmoothnessMode? = CarLifeSmoothnessMode(
        VideoFrameRate.DEFAULT,
        VideoResolutionScale.snap(startScaleTenths),
    )
        private set
    var best: CarLifeSmoothnessMode? = null
        private set

    fun report(result: SmoothnessOutcome) {
        val current = checkNotNull(candidate)
        when (result) {
            SmoothnessOutcome.STABLE -> {
                best = current
                low = current.fps + step
            }
            SmoothnessOutcome.OVERLOADED -> {
                when {
                    current.fps == VideoFrameRate.DEFAULT &&
                        current.scaleTenths > VideoResolutionScale.MIN_TENTHS -> {
                        candidate = current.copy(
                            fps = VideoFrameRate.DEFAULT,
                            scaleTenths = lowerTier(current.scaleTenths),
                        )
                        low = VideoFrameRate.DEFAULT
                        high = max
                        return
                    }
                    current.fps == VideoFrameRate.DEFAULT -> {
                        low = min
                        high = VideoFrameRate.DEFAULT - step
                        candidate = current.copy(fps = midpoint())
                        return
                    }
                    else -> high = current.fps - step
                }
            }
            SmoothnessOutcome.DECODER_FAILED,
            SmoothnessOutcome.CODEC_NOT_SELECTED,
            SmoothnessOutcome.UNVERIFIED
            -> {
                candidate = null
                return
            }
        }
        candidate = when {
            low <= high -> current.copy(fps = midpoint())
            else -> null
        }
    }

    private fun lowerTier(tenths: Int): Int =
        VideoResolutionScale.STEPS_TENTHS.firstOrNull { it < tenths }
            ?: VideoResolutionScale.MIN_TENTHS

    private fun midpoint(): Int = low + ((high - low) / step / 2) * step
}

internal fun classifyCarLifeSmoothness(
    mode: CarLifeSmoothnessMode,
    sample: VideoSmoothnessSample,
): SmoothnessOutcome {
    if (sample.durationNs <= 0 || sample.longestInputGapNs > 250_000_000L) {
        return SmoothnessOutcome.UNVERIFIED
    }
    val seconds = sample.durationNs / 1_000_000_000.0
    val expected = (mode.fps - 2.5) * seconds
    if (sample.inputFrames < expected) return SmoothnessOutcome.UNVERIFIED
    return if (sample.outputFrames >= expected && sample.outputStalls < 3) {
        SmoothnessOutcome.STABLE
    } else {
        SmoothnessOutcome.OVERLOADED
    }
}
