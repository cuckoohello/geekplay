package com.geekplay.protocol.carlife

import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.vehicle.DisplaySize

/** Compiles the requested CarLife encoder canvas from the native display and user scale. */
object CarLifeVideoSize {
    const val MAX_WIDTH = 1920
    const val MAX_HEIGHT = 1080

    fun requested(displaySize: DisplaySize, scaleStep: Int): DisplaySize {
        val capScale = minOf(
            1.0,
            MAX_WIDTH.toDouble() / displaySize.widthPixels,
            MAX_HEIGHT.toDouble() / displaySize.heightPixels,
        )
        val (numerator, denominator) = VideoResolutionScale.ratio(scaleStep)
        val scale = capScale * numerator / denominator
        return DisplaySize(
            alignEven(displaySize.widthPixels * scale),
            alignEven(displaySize.heightPixels * scale),
        )
    }

    private fun alignEven(value: Double): Int =
        (value.toInt() and -2).coerceAtLeast(2)
}
