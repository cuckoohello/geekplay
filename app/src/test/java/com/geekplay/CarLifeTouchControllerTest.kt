package com.geekplay

import android.graphics.RectF
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeTouchControllerTest {
    private val controller = CarLifeTouchController()
    private val content = RectF(100f, 100f, 900f, 500f)

    @Test
    fun sequenceBeginningInsideContentIsForwardedThroughUp() {
        val down = event(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
        val move = event(MotionEvent.ACTION_MOVE, listOf(300f to 300f))
        val up = event(MotionEvent.ACTION_UP, listOf(300f to 300f))

        assertEquals(
            CarLifeTouchAction.FORWARD_TO_PROJECTION,
            controller.onTouch(down, content),
        )
        assertEquals(
            CarLifeTouchAction.FORWARD_TO_PROJECTION,
            controller.onTouch(move, content),
        )
        assertEquals(
            CarLifeTouchAction.FORWARD_TO_PROJECTION,
            controller.onTouch(up, content),
        )
        down.recycle()
        move.recycle()
        up.recycle()
    }

    @Test
    fun sequenceBeginningOutsideContentIsConsumed() {
        val down = event(MotionEvent.ACTION_DOWN, listOf(50f to 50f))
        val move = event(MotionEvent.ACTION_MOVE, listOf(200f to 200f))

        assertEquals(CarLifeTouchAction.CONSUME, controller.onTouch(down, content))
        assertEquals(CarLifeTouchAction.CONSUME, controller.onTouch(move, content))
        down.recycle()
        move.recycle()
    }

    @Test
    fun threeFingerSwipeIsForwardedWithoutAHostReturnTrigger() {
        val down = event(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
        val pointerDown = event(
            MotionEvent.ACTION_POINTER_DOWN or
                (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(
                200f to 200f,
                300f to 200f,
                400f to 200f,
            ),
        )

        val move = event(MotionEvent.ACTION_MOVE, listOf(200f to 300f, 300f to 300f, 400f to 300f))
        val up = event(MotionEvent.ACTION_UP, listOf(200f to 300f))
        for (touch in listOf(down, pointerDown, move, up)) {
            assertEquals(CarLifeTouchAction.FORWARD_TO_PROJECTION, controller.onTouch(touch, content))
        }
        down.recycle()
        pointerDown.recycle()
        move.recycle()
        up.recycle()
    }

    private fun event(
        action: Int,
        points: List<Pair<Float, Float>>,
    ): MotionEvent {
        val properties = Array(points.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(points.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = points[index].first
                y = points[index].second
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(
            0L,
            16L,
            action,
            points.size,
            properties,
            coordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            0,
            0,
        )
    }
}
