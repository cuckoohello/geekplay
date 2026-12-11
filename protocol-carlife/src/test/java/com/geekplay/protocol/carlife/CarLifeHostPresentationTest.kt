package com.geekplay.protocol.carlife

import android.view.MotionEvent
import android.view.Surface
import com.geekplay.media.host.HostPointerAction
import com.geekplay.media.host.HostPointerContact
import com.geekplay.media.host.HostPointerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeHostPresentationTest {
    @Test
    fun forwardsSingleContactInContentLocalCoordinates() {
        val delegate = FakePresentation()
        val adapter = CarLifeHostPresentation(delegate)

        assertTrue(
            adapter.sendPointerFrame(
                HostPointerFrame(
                    HostPointerAction.MOVE,
                    400,
                    200,
                    listOf(HostPointerContact(7, 120f, 80f, true)),
                ),
            ),
        )

        assertEquals(Touch(MotionEvent.ACTION_MOVE, 120f, 80f, 400, 200), delegate.touch)
    }

    @Test
    fun forwardsTwoContactPointerDownWithSecondContactCoordinates() {
        val delegate = FakePresentation()
        val adapter = CarLifeHostPresentation(delegate)

        assertTrue(
            adapter.sendPointerFrame(
                HostPointerFrame(
                    HostPointerAction.DOWN,
                    400,
                    200,
                    listOf(HostPointerContact(0, 10f, 10f, true)),
                ),
            ),
        )
        assertTrue(
            adapter.sendPointerFrame(
                HostPointerFrame(
                    HostPointerAction.POINTER_DOWN,
                    400,
                    200,
                    listOf(
                        HostPointerContact(0, 10f, 10f, true),
                        HostPointerContact(1, 20f, 20f, true),
                    ),
                ),
            ),
        )
        assertEquals(Touch(261, 10f, 10f, 400, 200, 20f, 20f), delegate.touch)
    }

    private data class Touch(
        val action: Int,
        val x: Float,
        val y: Float,
        val width: Int,
        val height: Int,
        val pointerX: Float? = null,
        val pointerY: Float? = null,
    )

    private class FakePresentation : CarLifePresentation {
        override fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) = Unit
        var touch: Touch? = null

        override fun replaceSurface(surface: Surface?) = Unit
        override fun detachSurface(surface: Surface) = Unit
        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean {
            touch = Touch(action, viewX, viewY, viewWidth, viewHeight)
            return true
        }

        override fun sendTouch(
            action: Int,
            viewX: Float,
            viewY: Float,
            pointerX: Float?,
            pointerY: Float?,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean {
            touch = Touch(action, viewX, viewY, viewWidth, viewHeight, pointerX, pointerY)
            return true
        }

        override fun close() = Unit
    }
}
