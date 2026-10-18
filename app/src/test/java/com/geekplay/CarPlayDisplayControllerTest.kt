package com.geekplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.geekplay.media.host.HostDisplayUpdatePresentation
import com.geekplay.protocol.carplay.CarPlayRotationLayout
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.ui.host.HostVideoSurfaceListener
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiState
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayDisplayControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val shell = RecordingShell(context)
    private val presentation = RecordingDisplayPresentation()
    private var settingsOpen = false
    private var retryPending = false
    private var shuttingDown = false
    private var layout: CarPlayRotationLayout? = null
    private val changes = mutableListOf<CarPlayDisplayChange>()
    private val controller = CarPlayDisplayController(
        context = context,
        handler = Handler(Looper.getMainLooper()),
        shell = { shell },
        displayPresentation = { presentation },
        rotationLayout = { layout },
        settingsOpen = { settingsOpen },
        retryPending = { retryPending },
        shuttingDown = { shuttingDown },
        onChanged = changes::add,
        debounceMillis = 0L,
    )

    @Test
    fun firstMeasurementBecomesActiveWithoutRequestingReconcile() {
        controller.schedule(1_280, 720)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(DisplaySize(1_280, 720), controller.activeSize)
        assertEquals(1, changes.size)
        assertFalse(changes.single().shouldReconcile)
        assertFalse(changes.single().rotationApplied)
    }

    @Test
    fun supportedRotationUpdatesViewAreaWithoutReconnect() {
        layout = CarPlayRotationLayout(
            canvasSide = 1_280,
            landscapeArea = DisplaySize(1_280, 720),
            portraitArea = DisplaySize(720, 1_280),
            initialViewArea = CarPlayRotationLayout.LANDSCAPE_INDEX,
        )
        controller.attach(DisplaySize(1_280, 720), layout)

        controller.schedule(720, 1_280)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(changes.single().rotationApplied)
        assertFalse(changes.single().shouldReconcile)
        assertEquals(listOf(DisplaySize(720, 1_280)), presentation.updates)
        assertEquals(720, shell.geometry?.areaWidth)
        assertEquals(1_280, shell.geometry?.areaHeight)
    }

    @Test
    fun unsupportedResizeRequestsOneCoordinatorReconcileDecision() {
        controller.attach(DisplaySize(1_280, 720), layout = null)

        controller.schedule(1_920, 1_080)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(changes.single().rotationApplied)
        assertTrue(changes.single().shouldReconcile)
    }

    @Test
    fun settingsViewportCannotReplaceActiveProjectionSize() {
        controller.attach(DisplaySize(1_280, 720), layout = null)
        settingsOpen = true

        controller.schedule(1_000, 650)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(DisplaySize(1_280, 720), controller.activeSize)
        assertTrue(changes.isEmpty())
    }

    private class RecordingDisplayPresentation : HostDisplayUpdatePresentation {
        val updates = mutableListOf<DisplaySize>()

        override fun updateDisplay(size: DisplaySize): Boolean {
            updates += size
            return true
        }
    }

    private class RecordingShell(context: Context) : HostUiShell {
        override val root = android.widget.FrameLayout(context)
        override val videoView = root
        override var videoContentBounds: android.graphics.RectF? = null
        var geometry: HostVideoGeometry? = null

        override fun render(state: HostUiState) = Unit
        override fun renderSettings(state: HostSettingsUiState) = Unit
        override fun setVideoSurfaceListener(listener: HostVideoSurfaceListener?) = Unit
        override fun setVideoGeometry(geometry: HostVideoGeometry?) {
            this.geometry = geometry
        }
        override fun setStageMaxWidth(widthPixels: Int) = Unit
        override fun setLogText(text: CharSequence) = Unit
        override fun scrollLogsToBottom() = Unit
        override fun addContentOverlay(
            view: android.view.View,
            layoutParams: android.widget.FrameLayout.LayoutParams,
        ) = Unit
        override fun removeContentOverlay(view: android.view.View) = Unit
        override fun navigateSettingsBack(): Boolean = false
        override fun settingsNavigationDestination(): String? = null
        override fun close() = Unit
    }
}
