package com.geekplay.media

import android.graphics.RectF
import android.view.MotionEvent
import com.geekplay.airplay.AirPlayContact

/** Converts Android MotionEvents into normalized CarPlay touch contacts. */
object CarPlayTouchMapper {
    private const val MAX_CONTACTS = 2

    fun contacts(
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        canvasBounds: RectF? = null,
    ): List<AirPlayContact> {
        val width = (canvasBounds?.width() ?: viewWidth.toFloat()).coerceAtLeast(1f)
        val height = (canvasBounds?.height() ?: viewHeight.toFloat()).coerceAtLeast(1f)
        val left = canvasBounds?.left ?: 0f
        val top = canvasBounds?.top ?: 0f
        val action = event.actionMasked
        val liftedIndex = if (action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val allUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        val count = minOf(MAX_CONTACTS, event.pointerCount)
        val contacts = ArrayList<AirPlayContact>(count)
        for (index in 0 until count) {
            contacts.add(
                AirPlayContact(
                    id = index,
                    x = ((event.getX(index).toDouble() - left) / width).coerceIn(0.0, 1.0),
                    y = ((event.getY(index).toDouble() - top) / height).coerceIn(0.0, 1.0),
                    down = !allUp && index != liftedIndex,
                ),
            )
        }
        return contacts
    }
}
