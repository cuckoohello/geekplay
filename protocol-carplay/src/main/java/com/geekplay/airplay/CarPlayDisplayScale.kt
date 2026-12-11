package com.geekplay.airplay

import com.geekplay.configuration.VideoResolutionScale

/** Applies one fixed resolution step to the AirPlay canvas. */
object CarPlayDisplayScale {
    const val MIN_STEP = VideoResolutionScale.MIN_STEP
    const val MAX_STEP = VideoResolutionScale.MAX_STEP
    const val DEFAULT_STEP = VideoResolutionScale.DEFAULT_STEP

    fun sanitize(step: Int): Int = VideoResolutionScale.sanitize(step)

    fun apply(display: AirPlayDisplayConfig, step: Int): AirPlayDisplayConfig {
        val value = sanitize(step)
        return display.copy(
            widthPixels = VideoResolutionScale.scalePixels(display.widthPixels, value),
            heightPixels = VideoResolutionScale.scalePixels(display.heightPixels, value),
        )
    }
}
