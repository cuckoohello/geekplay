package com.geekplay.configuration

import kotlin.math.abs

/**
 * Five user-selectable video resolution tiers, expressed in tenths of the native canvas.
 *
 * The steps preserve the display aspect ratio and stay within 30%..100%. Persisted values that
 * predate the tier list are snapped to the nearest tier so older settings remain usable.
 */
object VideoResolutionScale {
    val STEPS_TENTHS: List<Int> = listOf(10, 8, 6, 4, 3)

    const val MIN_TENTHS = 3
    const val MAX_TENTHS = 10
    const val DEFAULT_TENTHS = MAX_TENTHS

    fun sanitize(tenths: Int): Int = tenths.coerceIn(MIN_TENTHS, MAX_TENTHS)

    /** Nearest supported tier; ties prefer the sharper tier. */
    fun snap(tenths: Int): Int {
        val value = sanitize(tenths)
        return STEPS_TENTHS.minWithOrNull(
            compareBy<Int> { abs(it - value) }.thenByDescending { it },
        ) ?: DEFAULT_TENTHS
    }

    fun percent(tenths: Int): Int = sanitize(tenths) * 10

    fun scalePixels(pixels: Int, tenths: Int): Int {
        require(pixels > 0) { "pixels must be positive" }
        val scaled = ((pixels.toLong() * sanitize(tenths) + 5L) / 10L).toInt().coerceAtLeast(1)
        return if (scaled % 2 == 0) scaled else scaled + 1
    }
}
