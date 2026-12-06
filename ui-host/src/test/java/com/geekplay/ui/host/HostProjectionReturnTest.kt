package com.geekplay.ui.host

import android.app.Activity
import android.graphics.RectF
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import com.geekplay.configuration.ProjectionReturnMethod
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.geekPlayHostPalette
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], qualifiers = "w900dp-h600dp-mdpi")
class HostProjectionReturnTest {
    private data class Touch(val action: Int, val pointers: Int)
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val delivered = mutableListOf<Touch>()
    private var returns = 0
    private var settingsRequests = 0
    private var eventTime = 0L
    private var downTime = 0L
    private val waiting = object : HostWaitingUi {
        override val view = FrameLayout(activity)
        override fun render(state: HostUiState) = Unit
        override fun setStageMaxWidth(widthPixels: Int) = Unit
        override fun close() = Unit
    }
    private val settings = object : HostSettingsView {
        override val view = FrameLayout(activity)
        override fun render(state: HostSettingsUiState) = Unit
        override fun close() = Unit
    }
    private val shell = object : BaseHostUiShell(
        context = activity,
        settingsUi = settings,
        callbacks = HostUiCallbacks(
            onTouch = { _, event -> delivered.add(Touch(event.actionMasked, event.pointerCount)); true },
            onOpenSettings = { settingsRequests++ },
            onRetryConnection = {},
            onLayoutSizeChanged = { _, _ -> },
            commands = HostCommandCallbacks({}, { command ->
                assertEquals(HostConnectionCommand.OpenConnectionStatus, command)
                returns++
            }, {}, {}, {}),
        ),
        waitingUiFactory = { waiting },
        palette = geekPlayHostPalette(dark = true),
        videoOutput = HostVideoOutput.TEXTURE,
    ) {}.also { activity.setContentView(it.root) }
    private val state = HostUiState(
        settingsOpen = false,
        safeAreaEditorOpen = false,
        debugLogsEnabled = false,
        projection = testProjectionSettings(),
        connection = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED),
    )

    @Test
    fun buttonIsHiddenUntilATapThenHidesAfterThreeSecondsWithoutLosingThePhoneTap() {
        render(state)
        assertFalse(button().isShown)
        tap()
        assertTrue(button().isShown)
        assertEquals(listOf(Touch(MotionEvent.ACTION_DOWN, 1), Touch(MotionEvent.ACTION_UP, 1)), delivered)
        assertEquals(0, returns)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        render(state)
        assertTrue(button().isShown)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertFalse(button().isShown)
        shell.close()
    }

    @Test
    fun returnButtonScalesToCompactWindowsWhileKeepingItsTouchArea() {
        for (protocol in listOf("carplay", "carlife")) {
            for ((width, height, plate) in listOf(Triple(1920, 720, 64), Triple(1000, 560, 56),
                Triple(640, 360, 36), Triple(360, 640, 36))) {
                val connected = state.copy(
                    projection = testProjectionSettings(selectedProtocol = ProtocolId(protocol)),
                    mediaMuted = true,
                )
                render(connected, width, height)
                send(MotionEvent.ACTION_DOWN, listOf(width / 2f to height / 2f))
                send(MotionEvent.ACTION_UP, listOf(width / 2f to height / 2f))
                render(connected, width, height)
                val button = button()
                val hitSize = maxOf(48, plate)
                val iconSize = maxOf(20, plate / 2).toFloat()
                val inset = (hitSize - plate) / 2
                assertTrue(button.isShown)
                assertEquals(hitSize, button.width)
                assertEquals(hitSize, button.height)
                assertEquals(width - 16, button.right)
                assertEquals(height - 16, button.bottom)
                val backgroundInset = android.graphics.Rect()
                button.background.getPadding(backgroundInset)
                assertEquals(android.graphics.Rect(inset, inset, inset, inset), backgroundInset)
                val icon = RectF(button.drawable.bounds)
                button.imageMatrix.mapRect(icon)
                assertEquals(iconSize, icon.width(), 0.01f)
                assertEquals(iconSize, icon.height(), 0.01f)
                val notice = shell.root.descendants().filterIsInstance<TextView>().single { it.isShown }
                assertTrue(notice.right + 16 <= button.left)

                delivered.clear()
                val before = returns
                val hitCorner = listOf(button.left + 4f to button.top + 4f)
                send(MotionEvent.ACTION_DOWN, hitCorner)
                send(MotionEvent.ACTION_UP, hitCorner)
                assertEquals("$protocol ${width}x$height, forwarded touches $delivered", before + 1, returns)
                assertEquals(0, settingsRequests)
                assertTrue(delivered.isEmpty())
            }
        }
        shell.close()
    }

    @Test
    fun buttonModeForwardsEveryContactOfAThreeFingerSwipeForEitherProtocol() {
        for (protocol in listOf("carplay", "carlife")) {
            render(state.copy(projection = testProjectionSettings(selectedProtocol = ProtocolId(protocol))))
            delivered.clear()
            send(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(200f))
            send(MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(200f))
            send(MotionEvent.ACTION_MOVE, three(320f))
            send(MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(320f))
            send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(320f))
            send(MotionEvent.ACTION_UP, listOf(200f to 320f))
            assertEquals(listOf(
                Touch(MotionEvent.ACTION_DOWN, 1),
                Touch(MotionEvent.ACTION_POINTER_DOWN, 2),
                Touch(MotionEvent.ACTION_POINTER_DOWN, 3),
                Touch(MotionEvent.ACTION_MOVE, 3),
                Touch(MotionEvent.ACTION_POINTER_UP, 3),
                Touch(MotionEvent.ACTION_POINTER_UP, 2),
                Touch(MotionEvent.ACTION_UP, 1),
            ), delivered)
            assertEquals(0, returns)
            assertFalse(button().isShown)
        }
        shell.close()
    }

    @Test
    fun swipeModeCancelsThePhoneSequenceOnlyWhenCapturingAndReturnsAfterDownwardMovement() {
        render(state.copy(returnMethod = ProjectionReturnMethod.THREE_FINGER_SWIPE))
        send(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(200f))
        send(MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(200f))
        assertEquals(0, returns)
        assertEquals(listOf(
            Touch(MotionEvent.ACTION_DOWN, 1),
            Touch(MotionEvent.ACTION_POINTER_DOWN, 2),
            Touch(MotionEvent.ACTION_CANCEL, 3),
        ), delivered)
        send(MotionEvent.ACTION_MOVE, three(280f))
        assertEquals(1, returns)
        send(MotionEvent.ACTION_MOVE, three(320f))
        send(MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(320f))
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(320f))
        send(MotionEvent.ACTION_UP, listOf(200f to 320f))
        assertEquals(1, returns)
        assertEquals(3, delivered.size)
        tap()
        assertEquals(Touch(MotionEvent.ACTION_UP, 1), delivered.last())
        assertEquals(null, buttonOrNull())
        shell.close()
    }

    @Test
    fun horizontalOrInterruptedThreeFingerMovementDoesNotReturn() {
        render(state.copy(returnMethod = ProjectionReturnMethod.THREE_FINGER_SWIPE))
        send(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(200f))
        send(MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(200f))
        send(MotionEvent.ACTION_MOVE, three(210f).map { (x, y) -> (x + 200f) to y })
        send(MotionEvent.ACTION_POINTER_UP or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(210f))
        send(MotionEvent.ACTION_MOVE, two(400f))
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(400f))
        send(MotionEvent.ACTION_UP, listOf(200f to 400f))
        assertEquals(0, returns)
        assertEquals(listOf(
            Touch(MotionEvent.ACTION_DOWN, 1),
            Touch(MotionEvent.ACTION_POINTER_DOWN, 2),
            Touch(MotionEvent.ACTION_CANCEL, 3),
        ), delivered)
        shell.close()
    }

    @Test
    fun visitingTheConnectionPageKeepsTheVideoViewButBlocksProjectionInput() {
        render(state)
        val surfaceView = shell.videoView
        tap()
        button().performClick()
        assertEquals(1, returns)
        assertEquals(0, settingsRequests)
        render(state.copy(connectionStatusOpen = true))
        assertTrue(waiting.view.isShown)
        assertFalse(settings.view.isShown)
        assertEquals(null, buttonOrNull())
        delivered.clear()
        tap()
        assertTrue(delivered.isEmpty())
        render(state)
        assertTrue(shell.videoView === surfaceView)
        assertFalse(waiting.view.isShown)
        shell.close()
    }

    @Test
    fun draggingDoesNotRevealTheButtonAndChangingModeOrOpeningSettingsHidesIt() {
        render(state)
        send(MotionEvent.ACTION_DOWN, listOf(200f to 200f))
        send(MotionEvent.ACTION_MOVE, listOf(200f to 300f))
        send(MotionEvent.ACTION_UP, listOf(200f to 300f))
        assertFalse(button().isShown)
        tap()
        assertTrue(button().isShown)
        render(state.copy(returnMethod = ProjectionReturnMethod.THREE_FINGER_SWIPE))
        assertEquals(null, buttonOrNull())
        render(state)
        assertFalse(button().isShown)
        tap()
        button().performClick()
        assertEquals(1, returns)
        render(state.copy(settingsOpen = true))
        assertEquals(null, buttonOrNull())
        render(state)
        assertFalse(button().isShown)
        shell.close()
    }

    private fun render(value: HostUiState, width: Int = 900, height: Int = 600) {
        shell.render(value)
        shell.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        shell.root.layout(0, 0, width, height)
    }

    private fun buttonOrNull(): ImageButton? = shell.root.descendants().filterIsInstance<ImageButton>().singleOrNull {
        it.contentDescription == activity.getString(R.string.host_ui_return_to_geekplay)
    }
    private fun button(): ImageButton = checkNotNull(buttonOrNull())
    private fun tap() {
        send(MotionEvent.ACTION_DOWN, listOf(400f to 300f))
        send(MotionEvent.ACTION_UP, listOf(400f to 300f))
    }
    private fun two(y: Float) = listOf(200f to y, 300f to y)
    private fun three(y: Float) = two(y) + (400f to y)

    private fun send(action: Int, points: List<Pair<Float, Float>>) {
        val properties = Array(points.size) { index -> MotionEvent.PointerProperties().apply {
            id = index
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val coords = Array(points.size) { index -> MotionEvent.PointerCoords().apply {
            x = points[index].first
            y = points[index].second
            pressure = 1f
            size = 1f
        } }
        eventTime += 16
        if (action and MotionEvent.ACTION_MASK == MotionEvent.ACTION_DOWN) downTime = eventTime
        val event = MotionEvent.obtain(downTime, eventTime, action, points.size, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        try { shell.root.dispatchTouchEvent(event) } finally { event.recycle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) yieldAll(getChildAt(index).descendants())
        }
    }
}
