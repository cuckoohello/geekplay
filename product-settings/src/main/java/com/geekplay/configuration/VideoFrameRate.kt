package com.geekplay.configuration

/** Shared frame-rate bounds; each protocol stores its own selected value. */
object VideoFrameRate {
    const val MIN = 15
    const val MAX = 60
    const val STEP = 5
    const val DEFAULT = 30

    fun sanitize(value: Int): Int {
        val clamped = value.coerceIn(MIN, MAX)
        return ((clamped + STEP / 2) / STEP * STEP).coerceIn(MIN, MAX)
    }
}
