package com.geekplay.media.host

import android.graphics.RectF
import android.view.MotionEvent

/**
 * Captures one Android pointer event as an immutable host frame.
 *
 * Gesture ownership stays above this mapper. Callers must consume settings gestures before
 * forwarding the resulting frame to a protocol presentation.
 */
object AndroidHostPointerFrameMapper {
    fun map(
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        contentBounds: RectF? = null,
        actionOverride: HostPointerAction? = null,
    ): HostPointerFrame {
        val width = (contentBounds?.width() ?: viewWidth.toFloat())
            .coerceAtLeast(1f)
        val height = (contentBounds?.height() ?: viewHeight.toFloat())
            .coerceAtLeast(1f)
        val left = contentBounds?.left ?: 0f
        val top = contentBounds?.top ?: 0f
        val action = actionOverride ?: event.actionMasked.toHostPointerAction()
        val liftedIndex =
            if (action == HostPointerAction.POINTER_UP) event.actionIndex else -1
        val allUp = action == HostPointerAction.UP || action == HostPointerAction.CANCEL
        val contacts = ArrayList<HostPointerContact>(event.pointerCount)
        for (index in 0 until event.pointerCount) {
            contacts += HostPointerContact(
                id = event.getPointerId(index),
                x = (event.getX(index) - left).coerceIn(0f, width),
                y = (event.getY(index) - top).coerceIn(0f, height),
                down = !allUp && index != liftedIndex,
            )
        }
        return HostPointerFrame(
            action = action,
            width = width.toInt().coerceAtLeast(1),
            height = height.toInt().coerceAtLeast(1),
            contacts = contacts,
        )
    }

    private fun Int.toHostPointerAction(): HostPointerAction =
        when (this) {
            MotionEvent.ACTION_DOWN -> HostPointerAction.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> HostPointerAction.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> HostPointerAction.MOVE
            MotionEvent.ACTION_POINTER_UP -> HostPointerAction.POINTER_UP
            MotionEvent.ACTION_UP -> HostPointerAction.UP
            MotionEvent.ACTION_CANCEL -> HostPointerAction.CANCEL
            else -> HostPointerAction.OTHER
        }
}
