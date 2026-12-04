package com.geekplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.ui.host.HostVideoSurfaceListener
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class CarPlayDisplayControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val shell = RecordingShell(context)
    private var settingsOpen = false
    private var retryPending = false
    private var shuttingDown = false
    private val changes = mutableListOf<CarPlayDisplayChange>()
    private val controller = CarPlayDisplayController(
        context = context,
        handler = Handler(Looper.getMainLooper()),
        shell = { shell },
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
    }

    @Test
    fun orientationChangeRequestsRectangularRenegotiation() {
        controller.attach(DisplaySize(1_280, 720))

        controller.schedule(720, 1_280)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(changes.single().shouldReconcile)
        assertNull(shell.geometry)
    }

    @Test
    fun showingNativeBarsOnTheConnectionPageDoesNotRenegotiateCarPlay() {
        val fullWindow = DisplaySize(1_920, 720)
        controller.attach(fullWindow)
        listOf(DisplaySize(1_920, 590), fullWindow).forEach { measured ->
            val target = resolveProjectionDisplaySize(fullWindow, measured, null, HostSystemBarsVisibility(true, true))
            controller.schedule(target.widthPixels, target.heightPixels)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(fullWindow, controller.activeSize)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun settingsViewportCannotReplaceActiveProjectionSize() {
        controller.attach(DisplaySize(1_280, 720))
        settingsOpen = true

        controller.schedule(1_000, 650)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(DisplaySize(1_280, 720), controller.activeSize)
        assertTrue(changes.isEmpty())
    }

    private class RecordingShell(context: Context) : HostUiShell {
        override var debugLogsCollapsed = false
        override val root = android.widget.FrameLayout(context)
        override val videoView = root
        override var videoContentBounds: android.graphics.RectF? = null
        var geometry: HostVideoGeometry? = null

        override fun render(state: HostUiState) = Unit
        override fun renderSettings(state: HostSettingsUiState) = Unit
        override fun setPalette(palette: com.geekplay.ui.host.HostSettingsPalette) = Unit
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
