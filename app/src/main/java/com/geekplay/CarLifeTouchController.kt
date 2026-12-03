package com.geekplay

import android.graphics.RectF
import android.view.MotionEvent

internal enum class CarLifeTouchAction {
    FORWARD_TO_PROJECTION,
    CONSUME,
}

/**
 * Owns CarLife's content-bounds touch-sequence validity, not host navigation gestures.
 */
internal class CarLifeTouchController {
    private var sequenceActive = false

    fun onTouch(
        event: MotionEvent,
        contentBounds: RectF?,
    ): CarLifeTouchAction {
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
}
