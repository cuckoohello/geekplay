package com.geekplay

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlaySettingsGestureControllerTest {
    private val controller = CarPlaySettingsGestureController(
        swipeDistancePixels = 72f,
    )

    @Test
    fun regularTouchIsForwardedToProjection() {
        val event = event(
            action = MotionEvent.ACTION_DOWN,
            points = listOf(500f to 300f),
        )

        assertEquals(
            CarPlaySettingsGestureAction.FORWARD_TO_PROJECTION,
            controller.onTouch(event, 1_000, 600, edgeGestureEnabled = true),
        )
        event.recycle()
    }

    @Test
    fun threeFingerDownwardSwipeCancelsProjectionThenOpensSettings() {
        val down = event(
            action = MotionEvent.ACTION_POINTER_DOWN or
                (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            points = listOf(
                200f to 100f,
                400f to 100f,
                600f to 100f,
            ),
        )
        val move = event(
            action = MotionEvent.ACTION_MOVE,
            points = listOf(
                200f to 190f,
                400f to 190f,
                600f to 190f,
            ),
        )

        assertEquals(
            CarPlaySettingsGestureAction.CANCEL_PROJECTION_TOUCHES,
            controller.onTouch(down, 1_000, 600, edgeGestureEnabled = false),
        )
        assertEquals(
            CarPlaySettingsGestureAction.OPEN_SETTINGS,
            controller.onTouch(move, 1_000, 600, edgeGestureEnabled = false),
        )
        down.recycle()
        move.recycle()
    }

    @Test
    fun optionalLeftEdgeGestureRequiresTopStartAndBottomFinish() {
        val down = event(
            action = MotionEvent.ACTION_DOWN,
            points = listOf(50f to 50f),
        )
        val up = event(
            action = MotionEvent.ACTION_UP,
            points = listOf(50f to 550f),
        )

        assertEquals(
            CarPlaySettingsGestureAction.CONSUME,
            controller.onTouch(down, 1_000, 600, edgeGestureEnabled = true),
        )
        assertEquals(
            CarPlaySettingsGestureAction.OPEN_SETTINGS,
            controller.onTouch(up, 1_000, 600, edgeGestureEnabled = true),
        )
        down.recycle()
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
