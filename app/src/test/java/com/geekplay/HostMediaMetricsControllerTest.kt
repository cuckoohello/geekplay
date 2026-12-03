package com.geekplay

import android.content.Context
import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.ui.host.HostVideoSurfaceListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostMediaMetricsControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var enabled = true
    private var visible = true
    private var shell = RecordingShell(context)
    private val presentationMonitors = mutableListOf<MediaMetricsMonitor?>()
    private val controller = HostMediaMetricsController(
        context = context,
        shell = { shell },
        enabled = { enabled },
        fpsAxisMax = { 60f },
        setPresentationMonitor = presentationMonitors::add,
    )

    @Test
    fun clickCollapsesAndExpandsWithoutLosingStateOnUpdatesOrRemount() {
        shell.root.layout(0, 0, 900, 600)
        controller.update(visible)
        val overlay = shell.root.getChildAt(0)
        val firstMonitor = presentationMonitors.last()
        assertTrue(overlay.performClick())
        val collapsedWidth = (96 * context.resources.displayMetrics.density).toInt()
        val collapsedHeight = (48 * context.resources.displayMetrics.density).toInt()
        assertEquals(collapsedWidth, overlay.layoutParams.width)
        assertEquals(collapsedHeight, overlay.layoutParams.height)
        visible = false
        controller.update(visible)
        visible = true
        controller.update(visible)
        controller.updateLayout(600, 900)
        assertEquals(collapsedWidth, overlay.layoutParams.width)
        assertEquals(collapsedHeight, overlay.layoutParams.height)
        assertSame(firstMonitor, presentationMonitors.last())

        controller.prepareForShellReplacement()
        shell = RecordingShell(context)
        shell.root.layout(0, 0, 600, 900)
        controller.update(visible)
        val remounted = shell.root.getChildAt(0)
        assertEquals(collapsedWidth, remounted.layoutParams.width)
        assertTrue(remounted.performClick())
        assertEquals(200, remounted.layoutParams.width)
        assertEquals(300, remounted.layoutParams.height)
        assertSame(firstMonitor, presentationMonitors.last())
        controller.close()
    }

    @Test
    fun enableRemountAndDisablePreserveOneMonitorWithOneCurrentOverlay() {
        controller.update(visible)

        val firstMonitor = presentationMonitors.last()
        assertNotNull(firstMonitor)
        assertEquals(1, shell.root.childCount)
        controller.updateLayout(900, 600)
        assertEquals(300, shell.root.getChildAt(0).layoutParams.width)
        assertEquals(200, shell.root.getChildAt(0).layoutParams.height)

        visible = false
        controller.update(visible)
        assertEquals(View.GONE, shell.root.getChildAt(0).visibility)

        controller.prepareForShellReplacement()
        shell = RecordingShell(context)
        visible = true
        controller.update(visible)

        assertEquals(1, shell.root.childCount)
        assertSame(firstMonitor, presentationMonitors.last())

        enabled = false
        controller.update(visible)

        assertEquals(0, shell.root.childCount)
        assertNull(presentationMonitors.last())
    }

    @Test
    fun dragMovesMetricsWithoutCollapsingAndUpdatesDoNotResetPosition() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(shell.root)
        controller.updateLayout(900, 600)
        controller.update(visible)
        layout(900, 600)
        val panel = shell.root.getChildAt(0)
        for ((action, x, y) in listOf(Triple(MotionEvent.ACTION_DOWN, 30f, 30f),
            Triple(MotionEvent.ACTION_MOVE, 330f, 230f), Triple(MotionEvent.ACTION_UP, 330f, 230f))) {
            val event = MotionEvent.obtain(0, 1, action, x, y, 0)
            try { shell.root.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        assertEquals(300f, panel.x, 1f)
        assertEquals(200f, panel.y, 1f)
        assertFalse((panel as android.view.ViewGroup).getChildAt(0).let {
            (it as com.geekplay.ui.host.HostMediaMetricsOverlayView).collapsed
        })
        controller.update(visible)
        layout(900, 600)
        assertEquals(300f, panel.x, 1f)
        assertEquals(200f, panel.y, 1f)
        panel.performClick()
        layout(900, 600)
        assertEquals(300f, panel.x, 1f)
        assertEquals(200f, panel.y, 1f)
        controller.updateLayout(300, 200)
        layout(300, 200)
        assertTrue(panel.x >= 0 && panel.x + panel.width <= 300)
        assertTrue(panel.y >= 0 && panel.y + panel.height <= 200)
        controller.close()
        activity.finish()
    }

    private fun layout(width: Int, height: Int) {
        shell.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        shell.root.layout(0, 0, width, height)
    }

    private class RecordingShell(context: Context) : HostUiShell {
        override var debugLogsCollapsed = false
        override val root = FrameLayout(context)
        override val videoView: View = root
        override val videoContentBounds: android.graphics.RectF? = null

        override fun render(state: HostUiState) = Unit
        override fun renderSettings(state: HostSettingsUiState) = Unit
        override fun setPalette(palette: com.geekplay.ui.host.HostSettingsPalette) = Unit
        override fun setVideoSurfaceListener(listener: HostVideoSurfaceListener?) = Unit
        override fun setVideoGeometry(geometry: HostVideoGeometry?) = Unit
        override fun setStageMaxWidth(widthPixels: Int) = Unit
        override fun setLogText(text: CharSequence) = Unit
        override fun scrollLogsToBottom() = Unit

        override fun addContentOverlay(
            view: View,
            layoutParams: FrameLayout.LayoutParams,
        ) {
            root.addView(view, layoutParams)
        }

        override fun removeContentOverlay(view: View) {
            root.removeView(view)
        }

        override fun navigateSettingsBack(): Boolean = false
        override fun settingsNavigationDestination(): String? = null
        override fun close() = Unit
    }
}
