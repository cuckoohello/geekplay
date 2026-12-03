package com.geekplay.ui.host

import android.view.MotionEvent
import kotlin.math.abs

internal enum class HostReturnGestureAction {
    FORWARD,
    CANCEL_PROJECTION,
    CONSUME,
    RETURN_TO_HOST,
}

/** Only called when the user selects three-finger return; protocols still own touch delivery. */
internal class HostReturnGestureController(private val swipeDistancePixels: Float) {
    private var captured = false
    private var tracking = false
    private var startX = 0f
    private var startY = 0f

    fun onTouch(event: MotionEvent): HostReturnGestureAction {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) reset()
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
            event.pointerCount == 3 && !captured
        ) {
            captured = true
            tracking = true
            startX = event.centroid(horizontal = true)
            startY = event.centroid(horizontal = false)
            return HostReturnGestureAction.CANCEL_PROJECTION
        }
        if (!captured) return HostReturnGestureAction.FORWARD
        if (event.actionMasked == MotionEvent.ACTION_MOVE && tracking && event.pointerCount == 3) {
            val deltaX = abs(event.centroid(horizontal = true) - startX)
            val deltaY = event.centroid(horizontal = false) - startY
            if (deltaY >= swipeDistancePixels && deltaY >= deltaX * 1.15f) {
                tracking = false
                return HostReturnGestureAction.RETURN_TO_HOST
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_UP || event.pointerCount != 3) {
            tracking = false
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) reset()
        return HostReturnGestureAction.CONSUME
    }

    fun reset() {
        captured = false
        tracking = false
    }

    private fun MotionEvent.centroid(horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until pointerCount) total += if (horizontal) getX(index) else getY(index)
        return total / pointerCount
    }
}
