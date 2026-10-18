package com.geekplay

import android.view.MotionEvent
import kotlin.math.abs

internal enum class CarPlaySettingsGestureAction {
    FORWARD_TO_PROJECTION,
    CONSUME,
    CANCEL_PROJECTION_TOUCHES,
    OPEN_SETTINGS,
}

/**
 * Recognizes the two CarPlay host gestures that open settings.
 *
 * CarLife intentionally keeps its different three-finger behavior. This controller owns only the
 * state of CarPlay's optional corner gesture and its bounded three-finger downward swipe; it does
 * not forward protocol input or navigate the UI itself.
 */
internal class CarPlaySettingsGestureController(
    private val swipeDistancePixels: Float,
    private val swipeDirectionRatio: Float = DEFAULT_SWIPE_DIRECTION_RATIO,
) {
    private var threeFingerSequenceActive = false
    private var threeFingerTracking = false
    private var threeFingerStartX = 0f
    private var threeFingerStartY = 0f
    private var edgeGestureCaptured = false
    private var edgeGestureEligible = false

    init {
        require(swipeDistancePixels > 0f)
        require(swipeDirectionRatio > 0f)
    }

    fun onTouch(
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        edgeGestureEnabled: Boolean,
    ): CarPlaySettingsGestureAction {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                threeFingerSequenceActive = false
                threeFingerTracking = false
                edgeGestureCaptured =
                    edgeGestureEnabled &&
                        event.x in 0f..(viewWidth / EDGE_WIDTH_DIVISOR.toFloat()) &&
                        event.y in 0f..(viewHeight / EDGE_START_HEIGHT_DIVISOR.toFloat())
                edgeGestureEligible = edgeGestureCaptured
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (
                    event.pointerCount == SETTINGS_POINTER_COUNT &&
                    !threeFingerSequenceActive
                ) {
                    edgeGestureCaptured = false
                    edgeGestureEligible = false
                    threeFingerSequenceActive = true
                    threeFingerTracking = true
                    threeFingerStartX = event.pointerCentroid(horizontal = true)
                    threeFingerStartY = event.pointerCentroid(horizontal = false)
                    return CarPlaySettingsGestureAction.CANCEL_PROJECTION_TOUCHES
                }
            }
        }

        if (edgeGestureCaptured) {
            return when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    edgeGestureEligible = false
                    CarPlaySettingsGestureAction.CONSUME
                }
                MotionEvent.ACTION_MOVE -> {
                    if (
                        event.pointerCount != 1 ||
                        event.x !in 0f..(viewWidth / EDGE_WIDTH_DIVISOR.toFloat())
                    ) {
                        edgeGestureEligible = false
                    }
                    CarPlaySettingsGestureAction.CONSUME
                }
                MotionEvent.ACTION_UP -> {
                    val shouldOpen =
                        edgeGestureEligible &&
                            event.x in 0f..(viewWidth / EDGE_WIDTH_DIVISOR.toFloat()) &&
                            event.y in
                            (viewHeight * EDGE_OPEN_HEIGHT_NUMERATOR.toFloat() /
                                EDGE_OPEN_HEIGHT_DENOMINATOR)..viewHeight.toFloat()
                    resetEdgeGesture()
                    if (shouldOpen) {
                        CarPlaySettingsGestureAction.OPEN_SETTINGS
                    } else {
                        CarPlaySettingsGestureAction.CONSUME
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    resetEdgeGesture()
                    CarPlaySettingsGestureAction.CONSUME
                }
                else -> CarPlaySettingsGestureAction.CONSUME
            }
        }

        if (threeFingerSequenceActive) {
            if (
                !threeFingerTracking ||
                event.pointerCount != SETTINGS_POINTER_COUNT
            ) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL,
                    -> resetThreeFingerGesture()
                    MotionEvent.ACTION_POINTER_UP -> threeFingerTracking = false
                }
                return CarPlaySettingsGestureAction.CONSUME
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val deltaX =
                    abs(event.pointerCentroid(horizontal = true) - threeFingerStartX)
                val deltaY =
                    event.pointerCentroid(horizontal = false) - threeFingerStartY
                if (
                    deltaY >= swipeDistancePixels &&
                    deltaY >= deltaX * swipeDirectionRatio
                ) {
                    resetThreeFingerGesture()
                    return CarPlaySettingsGestureAction.OPEN_SETTINGS
                }
            }
            return CarPlaySettingsGestureAction.CONSUME
        }

        return CarPlaySettingsGestureAction.FORWARD_TO_PROJECTION
    }

    private fun resetEdgeGesture() {
        edgeGestureCaptured = false
        edgeGestureEligible = false
    }

    private fun resetThreeFingerGesture() {
        threeFingerSequenceActive = false
        threeFingerTracking = false
    }

    private fun MotionEvent.pointerCentroid(horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until pointerCount) {
            total += if (horizontal) getX(index) else getY(index)
        }
        return total / pointerCount
    }

    private companion object {
        const val SETTINGS_POINTER_COUNT = 3
        const val EDGE_WIDTH_DIVISOR = 8
        const val EDGE_START_HEIGHT_DIVISOR = 4
        const val EDGE_OPEN_HEIGHT_NUMERATOR = 3
        const val EDGE_OPEN_HEIGHT_DENOMINATOR = 4
        const val DEFAULT_SWIPE_DIRECTION_RATIO = 1.15f
    }
}
