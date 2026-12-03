package com.geekplay.ui.host

import android.app.Activity
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], qualifiers = "mdpi")
class HostDebugLogOverlayTest {
    private val context = RuntimeEnvironment.getApplication()
    private val waiting = object : HostWaitingUi {
        override val view = FrameLayout(context)
        override fun render(state: HostUiState) = Unit
        override fun setStageMaxWidth(widthPixels: Int) = Unit
        override fun close() = Unit
    }
    private val settings = object : HostSettingsView {
        override val view = FrameLayout(context)
        override fun render(state: HostSettingsUiState) = Unit
        override fun close() = Unit
    }
    private val shell = object : BaseHostUiShell(
        context = context,
        settingsUi = settings,
        callbacks = HostUiCallbacks(
            onTouch = { _, _ -> false },
            onOpenSettings = {},
            onRetryConnection = {},
            onLayoutSizeChanged = { _, _ -> },
            commands = HostCommandCallbacks({}, {}, {}, {}, {}),
        ),
        waitingUiFactory = { waiting },
        palette = geekPlayHostPalette(dark = true),
        videoOutput = HostVideoOutput.TEXTURE,
    ) {}
    private val state = HostUiState(
        settingsOpen = false,
        safeAreaEditorOpen = false,
        debugLogsEnabled = true,
        projection = testProjectionSettings(),
    )
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setContentView(shell.root)
    }

    @Test
    fun tapsCollapseAndExpandLogsWhileUpdatesAndSettingsKeepTheCollapsedState() {
        shell.render(state)
        shell.setLogText("First message")
        layout(900, 600)
        val expanded = panel()
        assertEquals(720, expanded.width)
        assertEquals(360, expanded.height)
        shell.root.tap(expanded.x + 40f, expanded.y + 22f)
        layout(900, 600)
        val panel = shell.root.descendants().single {
            it.contentDescription == context.getString(R.string.host_ui_logs_expand)
        }
        assertEquals(72, panel.width)
        assertEquals(48, panel.height)
        assertTrue(waiting.view.isShown)

        shell.setLogText("Latest message")
        shell.render(state.copy(settingsOpen = true))
        assertFalse(panel.isShown)
        shell.render(state)
        layout(600, 900)
        assertEquals(72, panel.width)
        assertEquals(48, panel.height)
        assertTrue(panel.isShown)

        shell.root.tap(panel.left + 30f, panel.top + 24f)
        layout(600, 900)
        assertEquals(context.getString(R.string.host_ui_logs_collapse), panel.contentDescription)
        assertEquals(576, panel.width)
        assertEquals(360, panel.height)
        assertTrue(panel.descendants().filterIsInstance<TextView>().any {
            it.text == "Latest message" && it.isShown
        })
        shell.close()
    }

    @Test
    fun contentOverlayRemainsVisibleAndReceivesTapsAboveTheHomeAfterLogsCollapse() {
        var clicks = 0
        val overlay = View(context).apply { setOnClickListener { clicks++ } }
        shell.addContentOverlay(overlay, FrameLayout.LayoutParams(96, 48))
        shell.render(state)
        layout(900, 600)
        shell.root.tap(panel().x + 40f, panel().y + 22f)
        layout(900, 600)
        assertTrue(overlay.isShown)
        shell.root.tap(24f, 24f)
        assertEquals(1, clicks)
        val parent = overlay.parent as ViewGroup
        assertTrue(parent.indexOfChild(overlay) > parent.indexOfChild(waiting.view))
        shell.removeContentOverlay(overlay)
        assertEquals(null, overlay.parent)
        shell.close()
    }

    @Test
    @Config(qualifiers = "w1920dp-h720dp-land-mdpi")
    fun logTitleDragsWithoutCollapsingAndPositionSurvivesToggleAndResize() {
        shell.render(state)
        shell.setLogText("Message")
        layout(1920, 720)
        val panel = panel()
        val originalX = panel.x
        val originalY = panel.y
        shell.root.drag(originalX + 40f, originalY + 22f, originalX + 340f, originalY - 178f)
        assertEquals(originalX + 300f, panel.x, 1f)
        assertEquals(originalY - 200f, panel.y, 1f)
        assertFalse(shell.debugLogsCollapsed)
        val draggedX = panel.x
        val draggedY = panel.y
        shell.root.tap(panel.x + 30f, panel.y + 22f)
        layout(1920, 720)
        assertTrue(shell.debugLogsCollapsed)
        assertEquals(draggedX, panel.x, 1f)
        assertEquals(draggedY, panel.y, 1f)
        shell.root.tap(panel.x + 30f, panel.y + 22f)
        layout(1920, 720)
        assertFalse(shell.debugLogsCollapsed)
        assertEquals(draggedX, panel.x, 1f)
        assertEquals(draggedY, panel.y, 1f)
        layout(600, 400)
        assertTrue(panel.x >= 0 && panel.x + panel.width <= 600)
        assertTrue(panel.y >= 0 && panel.y + panel.height <= 400)
        shell.close()
    }

    @Test
    fun scrollingTheLogBodyDoesNotMoveOrCollapseTheWindow() {
        shell.render(state)
        shell.setLogText((1..100).joinToString("\n") { "Message $it" })
        layout(900, 600)
        shadowOf(Looper.getMainLooper()).idle()
        val panel = panel()
        val scroll = panel.descendants().filterIsInstance<android.widget.ScrollView>().single()
        scroll.scrollTo(0, 0)
        val x = panel.x
        val y = panel.y
        shell.root.drag(x + 120f, y + 180f, x + 120f, y + 80f)
        assertEquals(x, panel.x, 1f)
        assertEquals(y, panel.y, 1f)
        assertFalse(shell.debugLogsCollapsed)
        assertTrue(scroll.scrollY > 0)
        shell.close()
    }

    @Test
    @Config(qualifiers = "w1920dp-h720dp-land-mdpi")
    fun collapsedLogsStayReachableAtTheEdgesAndAfterExpanding() {
        shell.render(state)
        shell.debugLogsCollapsed = true
        layout(1920, 720)
        val panel = panel()
        shell.root.drag(panel.x + 30f, panel.y + 24f, 4000f, 3000f)
        assertTrue(shell.debugLogsCollapsed)
        assertEquals((panel.parent as View).width.toFloat() - panel.width, panel.x, 1f)
        assertEquals((panel.parent as View).height.toFloat() - panel.height, panel.y, 1f)
        shell.root.tap(panel.x + 30f, panel.y + 24f)
        layout(shell.root.width, shell.root.height)
        assertFalse(shell.debugLogsCollapsed)
        assertEquals((panel.parent as View).width.toFloat() - panel.width, panel.x, 1f)
        assertEquals((panel.parent as View).height.toFloat() - panel.height, panel.y, 1f)
        shell.root.drag(panel.x + 30f, panel.y + 22f, -3000f, -2000f)
        assertEquals(0f, panel.x, 1f)
        assertEquals(0f, panel.y, 1f)
        shell.close()
    }

    private fun panel(): View = shell.root.descendants().single {
        it.contentDescription == context.getString(if (shell.debugLogsCollapsed) R.string.host_ui_logs_expand else R.string.host_ui_logs_collapse)
    }

    private fun layout(width: Int, height: Int) {
        shell.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        shell.root.layout(0, 0, width, height)
        shell.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        shell.root.layout(0, 0, width, height)
    }

    private fun View.drag(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        for ((action, x, y) in listOf(Triple(MotionEvent.ACTION_DOWN, fromX, fromY),
            Triple(MotionEvent.ACTION_MOVE, toX, toY), Triple(MotionEvent.ACTION_UP, toX, toY))) {
            val event = MotionEvent.obtain(0, 1, action, x, y, 0)
            try { dispatchTouchEvent(event) } finally { event.recycle() }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.tap(x: Float, y: Float) {
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(0, 1, action, x, y, 0)
            try {
                dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
