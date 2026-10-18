package com.geekplay

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoGeometry
import com.geekplay.ui.host.HostVideoSurfaceListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayMediaMetricsOverlayControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var enabled = true
    private var visible = true
    private var shell = RecordingShell(context)
    private val presentationMonitors = mutableListOf<MediaMetricsMonitor?>()
    private val controller = CarPlayMediaMetricsOverlayController(
        context = context,
        shell = { shell },
        enabled = { enabled },
        visible = { visible },
        fpsAxisMax = { 60f },
        setPresentationMonitor = presentationMonitors::add,
    )

    @Test
    fun enableRemountAndDisablePreserveOneMonitorWithOneCurrentOverlay() {
        controller.update()

        val firstMonitor = presentationMonitors.last()
        assertNotNull(firstMonitor)
        assertEquals(1, shell.root.childCount)
        controller.updateLayout(900, 600)
        assertEquals(300, shell.root.getChildAt(0).layoutParams.width)
        assertEquals(200, shell.root.getChildAt(0).layoutParams.height)

        visible = false
        controller.update()
        assertEquals(View.GONE, shell.root.getChildAt(0).visibility)

        controller.prepareForShellReplacement()
        shell = RecordingShell(context)
        visible = true
        controller.update()

        assertEquals(1, shell.root.childCount)
        assertSame(firstMonitor, presentationMonitors.last())

        enabled = false
        controller.update()

        assertEquals(0, shell.root.childCount)
        assertNull(presentationMonitors.last())
    }

    private class RecordingShell(context: Context) : HostUiShell {
        override val root = FrameLayout(context)
        override val videoView: View = root
        override val videoContentBounds: android.graphics.RectF? = null

        override fun render(state: HostUiState) = Unit
        override fun renderSettings(state: HostSettingsUiState) = Unit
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
