package com.geekplay.media.host

import android.graphics.RectF
import android.view.InputDevice
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidHostPointerFrameMapperTest {
    @Test
    fun mapsLetterboxedCoordinatesIntoContentLocalSpace() {
        val event = singlePointerEvent(MotionEvent.ACTION_DOWN, 7, 150f, 80f)
        try {
            val frame = AndroidHostPointerFrameMapper.map(
                event = event,
                viewWidth = 300,
                viewHeight = 200,
                contentBounds = RectF(50f, 30f, 250f, 130f),
            )

            assertEquals(HostPointerAction.DOWN, frame.action)
            assertEquals(200, frame.width)
            assertEquals(100, frame.height)
            assertEquals(
                listOf(HostPointerContact(7, 100f, 50f, true)),
                frame.contacts,
            )
        } finally {
            event.recycle()
        }
    }

    @Test
    fun pointerUpMarksOnlyTheLiftedContactAsReleased() {
        val properties = arrayOf(
            pointerProperties(id = 3),
            pointerProperties(id = 9),
        )
        val coordinates = arrayOf(
            pointerCoordinates(10f, 20f),
            pointerCoordinates(30f, 40f),
        )
        val action = MotionEvent.ACTION_POINTER_UP or
            (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val event = MotionEvent.obtain(
            0,
            10,
            action,
            properties.size,
            properties,
            coordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        try {
            val frame = AndroidHostPointerFrameMapper.map(event, 100, 100)

            assertEquals(HostPointerAction.POINTER_UP, frame.action)
            assertEquals(
                listOf(
                    HostPointerContact(3, 10f, 20f, true),
                    HostPointerContact(9, 30f, 40f, false),
                ),
                frame.contacts,
            )
        } finally {
            event.recycle()
        }
    }

    private fun singlePointerEvent(
        action: Int,
        id: Int,
        x: Float,
        y: Float,
    ): MotionEvent =
        MotionEvent.obtain(
            0,
            10,
            action,
            1,
            arrayOf(pointerProperties(id)),
            arrayOf(pointerCoordinates(x, y)),
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )

    private fun pointerProperties(id: Int) =
        MotionEvent.PointerProperties().apply {
            this.id = id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }

    private fun pointerCoordinates(x: Float, y: Float) =
        MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }
}
