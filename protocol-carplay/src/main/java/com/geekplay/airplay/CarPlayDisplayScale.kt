package com.geekplay.airplay

import com.geekplay.configuration.VideoResolutionScale

/**
 * Display scaling uses tenths so the UI can expose only the supported 0.3x..1.0x steps.
 */
object CarPlayDisplayScale {
    const val MIN_TENTHS = VideoResolutionScale.MIN_TENTHS
    const val MAX_TENTHS = VideoResolutionScale.MAX_TENTHS
    const val DEFAULT_TENTHS = VideoResolutionScale.DEFAULT_TENTHS

    fun sanitize(tenths: Int): Int = VideoResolutionScale.sanitize(tenths)

    fun label(tenths: Int): String =
        "${VideoResolutionScale.percent(VideoResolutionScale.snap(tenths))}%"

    fun apply(display: AirPlayDisplayConfig, tenths: Int): AirPlayDisplayConfig {
        val value = sanitize(tenths)
        return display.copy(
            widthPixels = VideoResolutionScale.scalePixels(display.widthPixels, value),
            heightPixels = VideoResolutionScale.scalePixels(display.heightPixels, value),
        )
    }
}
