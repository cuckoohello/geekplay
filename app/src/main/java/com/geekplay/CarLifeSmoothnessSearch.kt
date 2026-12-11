package com.geekplay

import com.geekplay.configuration.VideoFrameRate
import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.media.VideoSmoothnessSample

internal data class CarLifeSmoothnessMode(
    val fps: Int,
    val scaleStep: Int,
)

/**
 * Keeps the requested 30 FPS baseline while stepping the resolution down. Only when the lowest
 * tier cannot sustain 30 FPS does the search start reducing the frame rate.
 */
internal class CarLifeSmoothnessSearch(
    maxFps: Int,
    startScaleStep: Int,
) {
    private val step = VideoFrameRate.STEP
    private val min = VideoFrameRate.MIN
    private val max = (maxFps / step * step).coerceIn(VideoFrameRate.DEFAULT, VideoFrameRate.MAX)
    private var low = VideoFrameRate.DEFAULT
    private var high = max
    var candidate: CarLifeSmoothnessMode? = CarLifeSmoothnessMode(
        VideoFrameRate.DEFAULT,
        VideoResolutionScale.snap(startScaleStep),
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
            SmoothnessOutcome.STABLE_SOURCE_LIMITED -> {
                best = current
                candidate = null
                return
            }
            SmoothnessOutcome.OVERLOADED -> {
                when {
                    current.fps == VideoFrameRate.DEFAULT &&
                        current.scaleStep > VideoResolutionScale.MIN_STEP -> {
                        candidate = current.copy(
                            fps = VideoFrameRate.DEFAULT,
                            scaleStep = lowerTier(current.scaleStep),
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

    private fun lowerTier(step: Int): Int =
        VideoResolutionScale.STEPS.firstOrNull { it < step }
            ?: VideoResolutionScale.MIN_STEP

    private fun midpoint(): Int = low + ((high - low) / step / 2) * step
}

internal fun classifyCarLifeSmoothness(
    mode: CarLifeSmoothnessMode,
    sample: VideoSmoothnessSample,
): SmoothnessOutcome {
    if (sample.durationNs <= 0) return SmoothnessOutcome.UNVERIFIED
    val seconds = sample.durationNs / 1_000_000_000.0
    if (sample.inputFrames < MIN_INPUT_FPS * seconds) return SmoothnessOutcome.UNVERIFIED
    val expected = (mode.fps - 2.5) * seconds
    val sourceSaturated = sample.inputFrames >= expected
    if (sourceSaturated && sample.longestInputGapNs > 250_000_000L) {
        return SmoothnessOutcome.UNVERIFIED
    }
    if (sample.outputFrames < sample.inputFrames * OUTPUT_KEEP_UP_RATIO) {
        return SmoothnessOutcome.OVERLOADED
    }
    return when {
        // CarLife encoders are content-driven: a static screen legitimately sends few frames.
        // Only judge the decoder against the frames the phone actually sent.
        !sourceSaturated -> SmoothnessOutcome.STABLE_SOURCE_LIMITED
        sample.outputFrames >= expected && sample.outputStalls < 3 -> SmoothnessOutcome.STABLE
        else -> SmoothnessOutcome.OVERLOADED
    }
}

private const val MIN_INPUT_FPS = 3.0
private const val OUTPUT_KEEP_UP_RATIO = 0.95
