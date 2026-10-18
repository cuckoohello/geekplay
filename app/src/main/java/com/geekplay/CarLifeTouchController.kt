package com.geekplay

import android.graphics.RectF
import android.view.MotionEvent

internal enum class CarLifeTouchAction {
    FORWARD_TO_PROJECTION,
    CONSUME,
    CANCEL_PROJECTION_AND_OPEN_SETTINGS,
}

/**
 * Owns CarLife's host touch-sequence validity and three-finger settings trigger.
 *
 * This remains separate from CarPlay's gesture controller: CarLife opens settings immediately on
 * the third contact and otherwise enforces a content-bounds sequence, while CarPlay recognizes
 * corner and directional gestures.
 */
internal class CarLifeTouchController {
    private var sequenceActive = false

    fun onTouch(
        event: MotionEvent,
        contentBounds: RectF?,
    ): CarLifeTouchAction {
        if (
            event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
            event.pointerCount >= SETTINGS_POINTER_COUNT
        ) {
            sequenceActive = false
            return CarLifeTouchAction.CANCEL_PROJECTION_AND_OPEN_SETTINGS
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (contentBounds != null && !contentBounds.contains(event.x, event.y)) {
                sequenceActive = false
                return CarLifeTouchAction.CONSUME
            }
            sequenceActive = true
        } else if (!sequenceActive) {
            return CarLifeTouchAction.CONSUME
        }

        if (
            event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            sequenceActive = false
        }
        return CarLifeTouchAction.FORWARD_TO_PROJECTION
    }

    private companion object {
        const val SETTINGS_POINTER_COUNT = 3
    }
}
