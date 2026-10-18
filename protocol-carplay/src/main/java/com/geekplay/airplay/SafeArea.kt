package com.geekplay.airplay

import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize

/** Resolves activity-space safe areas into the scaled AirPlay display coordinate space. */
object AirPlaySafeArea {
    /**
     * Converts a safe area stored against the activity size into insets for the scaled AirPlay
     * display. Coordinates are normalized by axis, so a stored width of 1900/1920 remains 1900/1920
     * of the negotiated display after the user's display scale has been applied.
     */
    fun toInsets(
        mapping: DisplayArea?,
        activitySize: DisplaySize,
        displaySize: DisplaySize,
    ): AirPlayInsets {
        val scaled = (mapping ?: DisplayArea.full(activitySize))
            .scaleFrom(activitySize, displaySize)
        val aligned = alignDimensionsToEven(
            scaled,
            displaySize,
        )
        return AirPlayInsets(
            top = aligned.top,
            bottom = displaySize.heightPixels - aligned.bottom,
            left = aligned.left,
            right = displaySize.widthPixels - aligned.right,
        )
    }

    private fun alignDimensionsToEven(
        area: DisplayArea,
        displaySize: DisplaySize,
    ): DisplayArea {
        var left = area.left
        var top = area.top
        var right = area.right
        var bottom = area.bottom
        if ((right - left) % 2 != 0) {
            if (right < displaySize.widthPixels) right += 1 else left -= 1
        }
        if ((bottom - top) % 2 != 0) {
            if (bottom < displaySize.heightPixels) bottom += 1 else top -= 1
        }
        return DisplayArea(
            left = left.coerceIn(0, displaySize.widthPixels - 1),
            top = top.coerceIn(0, displaySize.heightPixels - 1),
            right = right.coerceIn(left + 1, displaySize.widthPixels),
            bottom = bottom.coerceIn(top + 1, displaySize.heightPixels),
        )
    }
}
