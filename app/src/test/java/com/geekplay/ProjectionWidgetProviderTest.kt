package com.geekplay

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostUiState
import java.util.Locale
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23], qualifiers = "mdpi", application = Application::class)
class ProjectionWidgetProviderTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun resetProcessSummary() {
        ReflectionHelpers.setStaticField(ProjectionWidgetProvider::class.java, "currentState", null)
    }

    @Test
    fun projectionSummaryUsesTheActiveMethodAndExistingActionFlags() {
        val projection = testProjectionSettings()
        val method = projection.methodKeyFor(ProtocolId("carlife"))
        val capability = testHostConnectionCapability(method.protocol, ConnectionMethodKind.WIRELESS, true,
            methodKey = method, protocolDisplayName = "CarLife", methodDisplayName = "Wireless")
        val ui = HostUiState(false, false, false, projection, HostConnectionUiState(
            phase = HostConnectionPhase.CONNECTED, activeMethod = method, capabilities = listOf(capability),
            disconnectEnabled = true, returnToProjectionEnabled = true, status = "Internal connected detail",
        ))
        val state = projectionWidgetState(ui)
        assertEquals("CarLife · Wireless", state.identity)
        assertTrue(state.canReturn)
        assertTrue(state.canDisconnect)
        assertEquals("", state.detail)
        val stopped = projectionWidgetState(ui.copy(connection = ui.connection.copy(phase = HostConnectionPhase.STOPPING)))
        assertFalse(stopped.canReturn)
        assertFalse(stopped.canDisconnect)
    }

    @Test
    fun unknownWidgetOnlyOffersOpeningTheExistingLauncher() {
        val view = render(ProjectionWidgetState())
        assertEquals(context.getString(R.string.projection_widget_unknown), view.text(R.id.projection_widget_status))
        assertEquals(context.getString(R.string.projection_widget_open), view.text(R.id.projection_widget_primary_label))
        assertEquals(View.INVISIBLE, view.findViewById<View>(R.id.projection_widget_disconnect).visibility)
        view.findViewById<View>(R.id.projection_widget_primary).performClick()
        assertEquals(ComponentName(context, ProjectionLauncherActivity::class.java),
            shadowOf(context).nextStartedActivity.component)
    }

    @Test
    fun preparingNetworkUsesThePublicStepInsteadOfHotspotTechnicalDetails() {
        val ui = HostUiState(false, false, false, testProjectionSettings(), HostConnectionUiState(
            phase = HostConnectionPhase.CONNECTING, step = HostConnectionStep.NETWORK,
            status = "Hotspot ready: SSID, address and channel", disconnectEnabled = true,
        ))
        val state = projectionWidgetState(ui)
        assertEquals("", state.detail)
        assertEquals(context.getString(R.string.projection_widget_step_network),
            render(state).text(R.id.projection_widget_detail))
    }

    @Test
    fun connectedWidgetReturnsThroughTheLauncherAndHasAnExplicitPrivateDisconnectIntent() {
        val view = render(ProjectionWidgetState(HostConnectionPhase.CONNECTED, "CarPlay · Wireless",
            ConnectionMethodKind.WIRELESS, canReturn = true, canDisconnect = true))
        assertEquals(context.getString(R.string.projection_widget_return), view.text(R.id.projection_widget_primary_label))
        val stop = view.findViewById<View>(R.id.projection_widget_disconnect)
        assertEquals(View.VISIBLE, stop.visibility)
        stop.performClick()
        val intent = shadowOf(context).broadcastIntents.last()
        assertEquals(ComponentName(context, ProjectionWidgetProvider::class.java), intent.component)
        assertEquals("com.geekplay.widget.DISCONNECT", intent.action)
    }

    @Test
    fun connectingFailureAndStoppingHaveClearDifferentControls() {
        val pending = render(ProjectionWidgetState(HostConnectionPhase.CONNECTING, detail = "Preparing network", canDisconnect = true))
        assertEquals("Preparing network", pending.text(R.id.projection_widget_detail))
        assertEquals(context.getString(R.string.projection_widget_cancel), pending.text(R.id.projection_widget_disconnect))
        val failed = render(ProjectionWidgetState(HostConnectionPhase.FAILED, detail = "Phone unavailable"))
        assertEquals("Phone unavailable", failed.text(R.id.projection_widget_detail))
        assertEquals(View.INVISIBLE, failed.findViewById<View>(R.id.projection_widget_disconnect).visibility)
        val stopping = render(ProjectionWidgetState(HostConnectionPhase.STOPPING))
        assertFalse(stopping.findViewById<View>(R.id.projection_widget_primary).isEnabled)
        assertEquals(View.INVISIBLE, stopping.findViewById<View>(R.id.projection_widget_disconnect).visibility)
    }

    @Test
    fun disconnectGuardAllowsPendingCancellationButRejectsStaleConnectedAndRepeatedStop() {
        val connected = ProjectionWidgetState(HostConnectionPhase.CONNECTED, canDisconnect = true)
        val pending = connected.copy(phase = HostConnectionPhase.CONNECTING)
        assertTrue(ProjectionWidgetProvider.canDisconnect(pending, ProjectionPhase.IDLE, false, false))
        assertTrue(ProjectionWidgetProvider.canDisconnect(connected, ProjectionPhase.RUNNING, false, false))
        assertFalse(ProjectionWidgetProvider.canDisconnect(connected, ProjectionPhase.IDLE, false, false))
        assertFalse(ProjectionWidgetProvider.canDisconnect(connected, ProjectionPhase.STOPPING, false, false))
        assertFalse(ProjectionWidgetProvider.canDisconnect(connected, ProjectionPhase.RUNNING, true, false))
        assertFalse(ProjectionWidgetProvider.canDisconnect(connected, ProjectionPhase.RUNNING, false, true))
    }

    @Test
    fun serviceRefreshDoesNotErasePendingStartupAndClearsTerminalOwnership() {
        val manager = AppWidgetManager.getInstance(context)
        val ids = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)
        val ui = HostUiState(false, false, false, testProjectionSettings(), HostConnectionUiState(
            phase = HostConnectionPhase.CONNECTING, disconnectEnabled = true, status = "Waiting for permission",
        ))
        val owner = ProjectionApplication(stopCompletionExecutor = Executor(Runnable::run))
        ProjectionWidgetProvider.publish(context, ui)
        ProjectionWidgetProvider.refreshFromOwner(context, owner)
        assertEquals(context.getString(R.string.projection_widget_connecting),
            shadowOf(manager).getViewFor(ids[0]).text(R.id.projection_widget_status))
        ProjectionWidgetProvider.publish(context, ui.copy(connection = ui.connection.copy(
            phase = HostConnectionPhase.CONNECTED, returnToProjectionEnabled = true,
        )))
        ProjectionWidgetProvider.refreshFromOwner(context, owner, observedOwnership = true)
        assertEquals(context.getString(R.string.projection_widget_idle),
            shadowOf(manager).getViewFor(ids[0]).text(R.id.projection_widget_status))
    }

    @Test
    fun aNewWidgetGetsTheCurrentSummaryWithoutWaitingForAnotherSessionEvent() {
        val ui = HostUiState(false, false, false, testProjectionSettings(), HostConnectionUiState(
            phase = HostConnectionPhase.CONNECTED, returnToProjectionEnabled = true, disconnectEnabled = true,
        ))
        ProjectionWidgetProvider.publish(context, ui)
        val manager = AppWidgetManager.getInstance(context)
        val ids = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)
        assertEquals(context.getString(R.string.projection_widget_connected),
            shadowOf(manager).getViewFor(ids[0]).text(R.id.projection_widget_status))
    }

    @Test
    fun staleDisconnectAfterProcessRestartClearsTheOldDisplayWithoutStartingAnOwner() {
        val manager = AppWidgetManager.getInstance(context)
        val ids = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)
        ProjectionWidgetProvider.publish(context, HostUiState(false, false, false, testProjectionSettings(),
            HostConnectionUiState(phase = HostConnectionPhase.CONNECTED, disconnectEnabled = true)))
        resetProcessSummary()
        ProjectionWidgetProvider().onReceive(context,
            Intent(context, ProjectionWidgetProvider::class.java).setAction("com.geekplay.widget.DISCONNECT"))
        val view = shadowOf(manager).getViewFor(ids[0])
        assertEquals(context.getString(R.string.projection_widget_unknown), view.text(R.id.projection_widget_status))
        assertEquals(View.INVISIBLE, view.findViewById<View>(R.id.projection_widget_disconnect).visibility)
    }

    @Test
    fun widgetIsRegisteredForTheStandardHostAndItsDisconnectReceiverIsNotExported() {
        val info = context.packageManager.getReceiverInfo(ComponentName(context, ProjectionWidgetProvider::class.java),
            android.content.pm.PackageManager.GET_META_DATA)
        assertFalse(info.exported)
        assertEquals(R.xml.projection_widget_info, info.metaData.getInt("android.appwidget.provider"))
    }

    @Test
    fun phoneWidgetKeepsItsExistingTypographyAndActionSize() {
        val view = render(ProjectionWidgetState())
        val header = (view as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
        assertEquals(20, header.getChildAt(0).layoutParams.width)
        assertEquals(18f, (header.getChildAt(1) as TextView).textSize, 0.01f)
        assertEquals(26f, view.findViewById<TextView>(R.id.projection_widget_status).textSize, 0.01f)
        val primary = view.findViewById<android.view.ViewGroup>(R.id.projection_widget_primary)
        assertEquals(52, primary.getChildAt(0).layoutParams.width)
        assertEquals(14, primary.getChildAt(0).paddingLeft)
    }

    @Test
    @Config(sdk = [28], qualifiers = "sw720dp-w1920dp-h720dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideHeadUnitWidgetUsesOemScaleAndKeepsAllStatesInsideItsCard() {
        for (locale in listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            for ((width, height) in listOf(450 to 590, 480 to 590)) {
                var primaryBounds: android.graphics.Rect? = null
                for (phase in listOf(null) + HostConnectionPhase.entries) {
                    val identity = if (locale == Locale.SIMPLIFIED_CHINESE) "CarPlay · 无线" else "CarPlay · Wireless"
                    val failure = if (locale == Locale.SIMPLIFIED_CHINESE) "未找到手机，请打开应用检查配对" else "Phone unavailable. Open GeekPlay to check pairing."
                    val state = ProjectionWidgetState(phase, if (phase == null) "" else identity, ConnectionMethodKind.WIRELESS,
                        if (phase == HostConnectionPhase.FAILED) failure else "", phase == HostConnectionPhase.CONNECTED,
                        phase in setOf(HostConnectionPhase.CONNECTED, HostConnectionPhase.CONNECTING))
                    val view = ProjectionWidgetProvider.views(localized, state).apply(localized, FrameLayout(localized))
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, width, height)
                    val header = (view as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
                    assertEquals(49, header.getChildAt(0).width)
                    assertEquals(24f, (header.getChildAt(1) as TextView).textSize, 0.01f)
                    assertEquals(49f, view.findViewById<TextView>(R.id.projection_widget_status).textSize, 0.01f)
                    assertEquals(30f, view.findViewById<TextView>(R.id.projection_widget_detail).textSize, 0.01f)
                    val primary = view.findViewById<android.view.ViewGroup>(R.id.projection_widget_primary)
                    assertEquals(79, primary.getChildAt(0).width)
                    assertEquals(8, primary.getChildAt(0).paddingLeft)
                    for (id in listOf(R.id.projection_widget_primary, R.id.projection_widget_disconnect)) {
                        val action = view.findViewById<View>(id)
                        if (action.visibility != View.VISIBLE) continue
                        val bounds = android.graphics.Rect()
                        action.getDrawingRect(bounds)
                        view.offsetDescendantRectToMyCoords(action, bounds)
                        assertTrue("$width $height $phase $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                            bounds.right <= width && bounds.bottom <= height)
                        if (id == R.id.projection_widget_primary) {
                            primaryBounds?.let { assertEquals("Action moves with state", it, bounds) }
                            primaryBounds = android.graphics.Rect(bounds)
                        }
                    }
                    for (id in listOf(R.id.projection_widget_status, R.id.projection_widget_identity,
                        R.id.projection_widget_detail, R.id.projection_widget_primary_label)) {
                        val text = view.findViewById<TextView>(id)
                        if (text.visibility != View.VISIBLE) continue
                        assertTrue("$phase ${text.text} is clipped", text.top >= 0 && text.bottom <= (text.parent as View).height)
                        for (line in 0 until text.lineCount) assertEquals("$phase ${text.text}", 0, text.layout.getEllipsisCount(line))
                        assertEquals(text.text.length, text.layout.getLineEnd(text.lineCount - 1))
                    }
                }
            }
        }
    }

    @Test
    @Config(sdk = [28], qualifiers = "mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nativeStyleLayoutKeepsItsActionsInsideSmallAndE01SizedCards() {
        for (locale in listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE)) for ((width, height) in listOf(180 to 240, 450 to 590)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            val identity = if (locale == Locale.SIMPLIFIED_CHINESE) "CarPlay · 无线" else "CarPlay · Wireless"
            val failure = if (locale == Locale.SIMPLIFIED_CHINESE) "未找到手机，请打开应用检查配对" else "Phone unavailable. Open GeekPlay to check pairing."
            var primaryBounds: android.graphics.Rect? = null
            for (phase in listOf(null) + HostConnectionPhase.entries) {
                val state = ProjectionWidgetState(phase, if (phase == null) "" else identity, ConnectionMethodKind.WIRELESS,
                    if (phase == HostConnectionPhase.FAILED) failure else "", phase == HostConnectionPhase.CONNECTED,
                    phase in setOf(HostConnectionPhase.CONNECTED, HostConnectionPhase.CONNECTING))
                val view = ProjectionWidgetProvider.views(localized, state).apply(localized, FrameLayout(localized))
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, width, height)
                for (id in listOf(R.id.projection_widget_primary, R.id.projection_widget_disconnect)) {
                    val action = view.findViewById<View>(id)
                    if (action.visibility != View.VISIBLE) continue
                    val bounds = android.graphics.Rect()
                    action.getDrawingRect(bounds)
                    (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(action, bounds)
                    assertTrue("$width $height $phase $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                        bounds.right <= width && bounds.bottom <= height)
                    assertTrue(action.height >= 44)
                    if (id == R.id.projection_widget_primary) {
                        primaryBounds?.let { assertEquals("Primary action moves with state", it, bounds) }
                        primaryBounds = android.graphics.Rect(bounds)
                    }
                }
                for (id in listOf(R.id.projection_widget_status, R.id.projection_widget_primary_label)) {
                    val text = view.findViewById<TextView>(id)
                    assertTrue("$width $height $phase ${text.text}: ${text.top}..${text.bottom}/${(text.parent as View).height}, " +
                        "density=${localized.resources.displayMetrics.density}, textSize=${text.textSize}, " +
                        "header=${(view as android.view.ViewGroup).getChildAt(0).height}, padding=${view.paddingTop}",
                        text.top >= 0 && text.bottom <= (text.parent as View).height)
                    for (line in 0 until text.lineCount) assertEquals(0, text.layout.getEllipsisCount(line))
                    assertEquals(text.text.length, text.layout.getLineEnd(text.lineCount - 1))
                }
            }
        }
    }

    private fun render(state: ProjectionWidgetState): View =
        ProjectionWidgetProvider.views(context, state).apply(context, FrameLayout(context))

    private fun View.text(id: Int): String = findViewById<TextView>(id).text.toString()
}
