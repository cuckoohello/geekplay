package com.geekplay.ui.host

import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostSettingsSliderTest {
    @Test
    fun dragPreviewsSeveralValuesButSubmitsOnlyTheFinalValue() {
        val submitted = mutableListOf<Int>()
        val control = control(submitted)
        val slider = control.getChildAt(1) as SeekBar
        val preview = ((control.getChildAt(0) as LinearLayout).getChildAt(1) as TextView)

        slider.touch(MotionEvent.ACTION_DOWN, 60f)
        slider.touch(MotionEvent.ACTION_MOVE, 154f)
        assertEquals("50", preview.text.toString())
        slider.touch(MotionEvent.ACTION_MOVE, 220f)
        assertEquals("60", preview.text.toString())
        assertTrue(submitted.isEmpty())

        slider.touch(MotionEvent.ACTION_UP, 220f)
        assertEquals(listOf(60), submitted)
    }

    @Test
    fun directionKeysSubmitWithoutWaitingForATouchRelease() {
        val submitted = mutableListOf<Int>()
        val slider = control(submitted).getChildAt(1) as SeekBar

        slider.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))

        assertEquals(listOf(50), submitted)
    }

    @Test
    fun cancelledDragRestoresTheOriginalValueWithoutSubmitting() {
        val submitted = mutableListOf<Int>()
        val control = control(submitted)
        val slider = control.getChildAt(1) as SeekBar
        val preview = (control.getChildAt(0) as LinearLayout).getChildAt(1) as TextView

        slider.touch(MotionEvent.ACTION_DOWN, 60f)
        slider.touch(MotionEvent.ACTION_MOVE, 220f)
        assertEquals("60", preview.text.toString())
        slider.touch(MotionEvent.ACTION_CANCEL, 220f)

        assertEquals("40", preview.text.toString())
        assertTrue(submitted.isEmpty())
    }

    private fun control(submitted: MutableList<Int>): LinearLayout {
        val controls = HostSettingsControls(RuntimeEnvironment.getApplication(), geekPlayHostPalette(dark = false))
        return (controls.slider("Frame rate", listOf(30, 40, 50, 60), 40, Int::toString, submitted::add) as LinearLayout)
            .apply { getChildAt(1).layout(0, 0, 240, 48) }
    }

    private fun SeekBar.touch(action: Int, x: Float) {
        val event = MotionEvent.obtain(0, 0, action, x, 24f, 0)
        try {
            onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}
