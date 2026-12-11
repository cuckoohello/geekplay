package com.geekplay.configuration

import kotlin.math.abs

/**
 * Fixed five-tier video resolution ladder.
 *
 * Persisted values are stable step codes, not percentages: 10=1, 8=4/5, 7=2/3, 5=1/2, 3=1/3.
 * The ratio is applied to the native canvas, so every display size uses the same ladder.
 */
object VideoResolutionScale {
    val STEPS: List<Int> = listOf(10, 8, 7, 5, 3)

    const val MIN_STEP = 3
    const val MAX_STEP = 10
    const val DEFAULT_STEP = 10

    fun sanitize(step: Int): Int = step.coerceIn(MIN_STEP, MAX_STEP)

    /** Nearest supported step; ties prefer the sharper step. */
    fun snap(step: Int): Int {
        val value = sanitize(step)
        return STEPS.minWithOrNull(
            compareBy<Int> { abs(it - value) }.thenByDescending { it },
        ) ?: DEFAULT_STEP
    }

    /** Fixed ratio of one step, expressed as numerator/denominator. */
    fun ratio(step: Int): Pair<Int, Int> = when (snap(step)) {
        10 -> 1 to 1
        8 -> 4 to 5
        7 -> 2 to 3
        5 -> 1 to 2
        else -> 1 to 3
    }

    fun scalePixels(pixels: Int, step: Int): Int {
        require(pixels > 0) { "pixels must be positive" }
        val (numerator, denominator) = ratio(step)
        val scaled = ((pixels.toLong() * numerator + denominator / 2) / denominator)
            .toInt()
            .coerceAtLeast(1)
        return if (scaled % 2 == 0) scaled else scaled + 1
    }
}
