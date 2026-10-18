package com.geekplay.vehicle

/** Positive pixel dimensions of a display coordinate space. */
data class DisplaySize(
    val widthPixels: Int,
    val heightPixels: Int,
) {
    init {
        require(widthPixels > 0 && heightPixels > 0) {
            "Display dimensions must be positive"
        }
    }
}

/**
 * A non-empty, half-open rectangle in a display's pixel coordinate space.
 *
 * [left] and [top] are inclusive; [right] and [bottom] are exclusive.
 */
data class DisplayArea(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    init {
        require(left >= 0 && top >= 0 && right > left && bottom > top) {
            "Display area coordinates must describe a non-empty rectangle"
        }
    }

    val widthPixels: Int get() = right - left
    val heightPixels: Int get() = bottom - top

    fun clampTo(displaySize: DisplaySize): DisplayArea {
        val clampedLeft = left.coerceIn(0, displaySize.widthPixels - 1)
        val clampedTop = top.coerceIn(0, displaySize.heightPixels - 1)
        val clampedRight = right.coerceIn(clampedLeft + 1, displaySize.widthPixels)
        val clampedBottom = bottom.coerceIn(clampedTop + 1, displaySize.heightPixels)
        return DisplayArea(clampedLeft, clampedTop, clampedRight, clampedBottom)
    }

    fun scaleFrom(source: DisplaySize, target: DisplaySize): DisplayArea {
        val clamped = clampTo(source)
        val scaledLeft = scaleCoordinate(clamped.left, source.widthPixels, target.widthPixels)
            .coerceIn(0, target.widthPixels - 1)
        val scaledTop = scaleCoordinate(clamped.top, source.heightPixels, target.heightPixels)
            .coerceIn(0, target.heightPixels - 1)
        val scaledRight = scaleCoordinate(clamped.right, source.widthPixels, target.widthPixels)
            .coerceIn(scaledLeft + 1, target.widthPixels)
        val scaledBottom = scaleCoordinate(clamped.bottom, source.heightPixels, target.heightPixels)
            .coerceIn(scaledTop + 1, target.heightPixels)
        return DisplayArea(scaledLeft, scaledTop, scaledRight, scaledBottom)
    }

    companion object {
        fun full(displaySize: DisplaySize): DisplayArea =
            DisplayArea(0, 0, displaySize.widthPixels, displaySize.heightPixels)

        private fun scaleCoordinate(coordinate: Int, source: Int, target: Int): Int =
            ((coordinate.toLong() * target + source / 2L) / source).toInt()
    }
}
