package com.geekplay

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.media.ProjectionNowPlaying
import com.geekplay.media.ProjectionPlaybackStatus
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostUiState
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver
import java.util.Locale
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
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
        assertEquals(context.getString(R.string.projection_widget_open), view.contentDescription)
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
        assertEquals(context.getString(R.string.projection_widget_return), view.contentDescription)
        val stop = view.findViewById<View>(R.id.projection_widget_disconnect)
        assertEquals(View.VISIBLE, stop.visibility)
        stop.performClick()
        val intent = shadowOf(context).broadcastIntents.last()
        assertEquals(ComponentName(context, ProjectionWidgetProvider::class.java), intent.component)
        assertEquals("com.geekplay.widget.DISCONNECT", intent.action)
        assertNull(shadowOf(context).nextStartedActivity)
        view.performClick()
        assertEquals(ComponentName(context, ProjectionLauncherActivity::class.java),
            shadowOf(context).nextStartedActivity.component)
    }

    @Test
    fun connectingFailureAndStoppingHaveClearDifferentControls() {
        val pending = render(ProjectionWidgetState(HostConnectionPhase.CONNECTING, detail = "Preparing network", canDisconnect = true))
        assertEquals("Preparing network", pending.text(R.id.projection_widget_detail))
        assertEquals(context.getString(R.string.projection_widget_cancel), pending.text(R.id.projection_widget_disconnect_label))
        val failed = render(ProjectionWidgetState(HostConnectionPhase.FAILED, detail = "Phone unavailable"))
        assertEquals("Phone unavailable", failed.text(R.id.projection_widget_detail))
        assertEquals(View.INVISIBLE, failed.findViewById<View>(R.id.projection_widget_disconnect).visibility)
        val stopping = render(ProjectionWidgetState(HostConnectionPhase.STOPPING))
        assertTrue(stopping.isEnabled)
        stopping.performClick()
        assertEquals(ComponentName(context, ProjectionLauncherActivity::class.java),
            shadowOf(context).nextStartedActivity.component)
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
    fun phoneWidgetKeepsItsTypographyWithoutASeparateBrandedHeaderOrOpenButton() {
        val view = render(ProjectionWidgetState())
        assertEquals(26f, view.findViewById<TextView>(R.id.projection_widget_status).textSize, 0.01f)
        assertEquals(16f, view.findViewById<TextView>(R.id.projection_widget_disconnect_label).textSize, 0.01f)
        assertSame(view, view.findViewById<View>(R.id.projection_widget_primary))
        assertTrue(view.isClickable)
        assertEquals(3, (view as android.view.ViewGroup).childCount)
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
                        phase in setOf(HostConnectionPhase.CONNECTED, HostConnectionPhase.CONNECTING),
                        navigation = NavigationGuidance(NavigationManeuver.TURN_LEFT, nextRoad = "Road", distanceToNextManeuverMeters = 300),
                        songTitle = "Track", songArtist = "Artist")
                    val view = ProjectionWidgetProvider.views(localized, state).apply(localized, FrameLayout(localized))
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, width, height)
                    assertEquals(49f, view.findViewById<TextView>(R.id.projection_widget_status).textSize, 0.01f)
                    assertEquals(30f, view.findViewById<TextView>(R.id.projection_widget_detail).textSize, 0.01f)
                    assertSame(view, view.findViewById<View>(R.id.projection_widget_primary))
                    for (id in listOf(R.id.projection_widget_primary, R.id.projection_widget_disconnect)) {
                        val action = view.findViewById<View>(id)
                        if (action.visibility != View.VISIBLE) continue
                        val bounds = android.graphics.Rect()
                        action.getDrawingRect(bounds)
                        (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(action, bounds)
                        assertTrue("$width $height $phase $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                            bounds.right <= width && bounds.bottom <= height)
                        if (id == R.id.projection_widget_primary) {
                            assertEquals(android.graphics.Rect(0, 0, width, height), bounds)
                            primaryBounds?.let { assertEquals("Action moves with state", it, bounds) }
                            primaryBounds = android.graphics.Rect(bounds)
                        }
                    }
                    for (text in visibleTextViews(view)) {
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
                        assertEquals(android.graphics.Rect(0, 0, width, height), bounds)
                        primaryBounds?.let { assertEquals("Primary action moves with state", it, bounds) }
                        primaryBounds = android.graphics.Rect(bounds)
                    }
                }
                for (id in listOf(R.id.projection_widget_status, R.id.projection_widget_disconnect_label)) {
                    val text = view.findViewById<TextView>(id)
                    if (!visibleIn(view, text)) continue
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

    @Test
    fun cardTextAndBlankAreasOpenTheLauncherWithoutSendingDisconnect() {
        for (phase in listOf(null) + HostConnectionPhase.entries) {
            val view = render(ProjectionWidgetState(
                phase = phase, identity = "CarPlay · Wireless", canReturn = phase == HostConnectionPhase.CONNECTED,
                canDisconnect = phase in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.CONNECTED),
                navigation = NavigationGuidance(NavigationManeuver.TURN_LEFT, nextRoad = "Road", distanceToNextManeuverMeters = 300),
                songTitle = "Track", songArtist = "Artist",
            ))
            val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
            activity.setContentView(view)
            layout(view, 450, 590)
            val points = mutableListOf(225f to 4f, 4f to 586f)
            for (id in listOf(R.id.projection_widget_status, R.id.projection_widget_identity,
                R.id.projection_widget_detail, R.id.projection_widget_distance, R.id.projection_widget_navigation,
                R.id.projection_widget_road, R.id.projection_widget_navigation_icon, R.id.projection_widget_artwork_compact,
                R.id.projection_widget_song_title_compact, R.id.projection_widget_song_artist_compact)) {
                val child = view.findViewById<View>(id)
                if (!visibleIn(view, child)) continue
                val bounds = android.graphics.Rect()
                child.getDrawingRect(bounds)
                (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(child, bounds)
                points += bounds.exactCenterX() to bounds.exactCenterY()
            }
            for ((x, y) in points) {
                val broadcasts = shadowOf(context).broadcastIntents.size
                tap(view, x, y)
                assertEquals("$phase $x $y", ComponentName(context, ProjectionLauncherActivity::class.java),
                    shadowOf(context).nextStartedActivity?.component)
                assertNull(shadowOf(context).nextStartedActivity)
                assertEquals(broadcasts, shadowOf(context).broadcastIntents.size)
            }
            activity.finish()
        }
    }

    @Test
    fun disconnectTouchIsConfinedToItsButtonAndDoesNotAlsoOpenTheCard() {
        val view = render(ProjectionWidgetState(HostConnectionPhase.CONNECTED, canReturn = true, canDisconnect = true))
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(view)
        layout(view, 450, 590)
        val stop = view.findViewById<View>(R.id.projection_widget_disconnect)
        val bounds = android.graphics.Rect()
        stop.getDrawingRect(bounds)
        (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(stop, bounds)
        val broadcasts = shadowOf(context).broadcastIntents.size
        tap(view, bounds.exactCenterX(), bounds.exactCenterY())
        assertEquals(broadcasts + 1, shadowOf(context).broadcastIntents.size)
        assertEquals("com.geekplay.widget.DISCONNECT", shadowOf(context).broadcastIntents.last().action)
        assertNull(shadowOf(context).nextStartedActivity)
        activity.finish()
    }

    @Test
    fun navigationAndSongsReuseTheSummaryAndClearWhenTheirSourcesStop() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)[0]
        val ui = HostUiState(false, false, false, testProjectionSettings(), HostConnectionUiState(
            phase = HostConnectionPhase.CONNECTED, returnToProjectionEnabled = true, disconnectEnabled = true,
        ))
        ProjectionWidgetProvider.publish(context, ui)
        val song = ProjectionNowPlaying(title = "Track", artist = "Artist", status = ProjectionPlaybackStatus.PLAYING)
        ProjectionWidgetProvider.publishMedia(context, song)
        val sink = requireNotNull(ProjectionWidgetProvider.navigationSink(context, null))
        sink.showGuidance(NavigationGuidance(NavigationManeuver.TURN_LEFT, nextRoad = "Next road",
            distanceToNextManeuverMeters = 300))
        shadowOf(Looper.getMainLooper()).idle()
        var view = shadowOf(manager).getViewFor(id)
        assertEquals("Track", view.text(R.id.projection_widget_song_title_compact))
        assertEquals("Artist", view.text(R.id.projection_widget_song_artist_compact))
        assertEquals(View.GONE, view.findViewById<View>(R.id.projection_widget_navigation).visibility)
        assertTrue(view.contentDescription.toString().contains("Turn left"))
        assertEquals("300 m", view.text(R.id.projection_widget_distance))
        assertEquals("Next road", view.text(R.id.projection_widget_road))
        ProjectionWidgetProvider.publish(context, ui)
        view = shadowOf(manager).getViewFor(id)
        assertEquals("Track", view.text(R.id.projection_widget_song_title_compact))
        ProjectionWidgetProvider.publishMedia(context, song.copy(elapsedMillis = 1_000))
        assertSame("Playback position must not rebuild the widget", view, shadowOf(manager).getViewFor(id))
        ProjectionWidgetProvider.publishMedia(context, song.copy(status = ProjectionPlaybackStatus.STOPPED))
        assertEquals(View.GONE, shadowOf(manager).getViewFor(id).findViewById<View>(R.id.projection_widget_music_compact).visibility)
        assertEquals(View.GONE, shadowOf(manager).getViewFor(id).findViewById<View>(R.id.projection_widget_music).visibility)
        sink.showArrival()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(context.getString(R.string.projection_widget_arrived),
            shadowOf(manager).getViewFor(id).text(R.id.projection_widget_navigation))
        sink.clear()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.GONE, shadowOf(manager).getViewFor(id).findViewById<View>(R.id.projection_widget_navigation_panel).visibility)
        ProjectionWidgetProvider.publishMedia(context, song)
        sink.showGuidance(NavigationGuidance(NavigationManeuver.STRAIGHT))
        shadowOf(Looper.getMainLooper()).idle()
        ProjectionWidgetProvider.publish(context, ui.copy(connection = ui.connection.copy(phase = HostConnectionPhase.IDLE)))
        view = shadowOf(manager).getViewFor(id)
        assertEquals(View.GONE, view.findViewById<View>(R.id.projection_widget_navigation_panel).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.projection_widget_music).visibility)
    }

    @Test
    fun withoutWidgetsNavigationUsesOnlyAnEnabledVehicleOutput() {
        assertNull(ProjectionWidgetProvider.navigationSink(context, null))
        val vehicle = object : NavigationGuidanceSink {
            override fun showGuidance(guidance: NavigationGuidance) = Unit
            override fun showArrival() = Unit
            override fun clear() = Unit
        }
        assertSame(vehicle, ProjectionWidgetProvider.navigationSink(context, vehicle))
    }

    @Test
    fun widgetNavigationAndTheOptionalVehicleOutputReceiveTheSameGuidance() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)[0]
        ProjectionWidgetProvider.publish(context, HostUiState(false, false, false, testProjectionSettings(),
            HostConnectionUiState(phase = HostConnectionPhase.CONNECTED)))
        val calls = mutableListOf<String>()
        val vehicle = object : NavigationGuidanceSink {
            override fun showGuidance(guidance: NavigationGuidance) { calls += guidance.nextRoad }
            override fun showArrival() { calls += "arrival" }
            override fun clear() { calls += "clear" }
        }
        val sink = requireNotNull(ProjectionWidgetProvider.navigationSink(context, vehicle))
        sink.showGuidance(NavigationGuidance(NavigationManeuver.TURN_RIGHT, nextRoad = "Road"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Road", shadowOf(manager).getViewFor(id).text(R.id.projection_widget_road))
        sink.showArrival()
        sink.clear()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("Road", "arrival", "clear"), calls)
    }

    @Test
    fun navigationKeepsRoundaboutExitAndDoesNotInventATurnForUnknownManeuvers() {
        val state = ProjectionWidgetState(HostConnectionPhase.CONNECTED,
            navigation = NavigationGuidance(NavigationManeuver.ENTER_ROUNDABOUT, roundaboutExit = 3,
                distanceToNextManeuverMeters = 1_500))
        assertEquals("Exit 3", render(state).text(R.id.projection_widget_navigation))
        assertTrue(render(state).contentDescription.toString().contains("Enter roundabout, exit 3"))
        assertEquals("1.5 km", render(state).text(R.id.projection_widget_distance))
        val unknown = state.copy(navigation = NavigationGuidance(NavigationManeuver.CURRENT_POSITION))
        assertEquals(context.getString(R.string.projection_widget_navigation_current),
            render(unknown).text(R.id.projection_widget_navigation))
    }

    @Test
    @Config(sdk = [28], qualifiers = "mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun navigationAndSongRowsFitSmallAndWideCardsAndAreHiddenOutsideConnectedState() {
        for (locale in listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            for ((width, height) in listOf(180 to 240, 450 to 590)) {
                val state = ProjectionWidgetState(HostConnectionPhase.CONNECTED, identity = "CarPlay",
                    canReturn = true, canDisconnect = true,
                    navigation = NavigationGuidance(NavigationManeuver.TURN_LEFT, nextRoad = "Road", distanceToNextManeuverMeters = 300),
                    songTitle = "Track", songArtist = "Artist")
                val view = ProjectionWidgetProvider.views(localized, state).apply(localized, FrameLayout(localized))
                layout(view, width, height)
                for (text in visibleTextViews(view)) {
                    val bounds = android.graphics.Rect()
                    text.getDrawingRect(bounds)
                    (view as android.view.ViewGroup).offsetDescendantRectToMyCoords(text, bounds)
                    assertTrue("$width $height ${text.text} $bounds", bounds.top >= 0 && bounds.bottom <= height)
                    for (line in 0 until text.lineCount) assertEquals(0, text.layout.getEllipsisCount(line))
                    assertEquals(text.text.length, text.layout.getLineEnd(text.lineCount - 1))
                }
                for (phase in HostConnectionPhase.entries.filter { it != HostConnectionPhase.CONNECTED }) {
                    val inactive = ProjectionWidgetProvider.views(localized, state.copy(phase = phase)).apply(localized, FrameLayout(localized))
                    assertEquals(View.GONE, inactive.findViewById<View>(R.id.projection_widget_navigation_panel).visibility)
                    assertEquals(View.GONE, inactive.findViewById<View>(R.id.projection_widget_music).visibility)
                }
            }
        }
    }

    @Test
    fun connectedContentUsesNavigationFirstOrMusicFocusWithoutAStatusHeadline() {
        val song = ProjectionWidgetState(HostConnectionPhase.CONNECTED, songTitle = "Track", songArtist = "Artist")
        val focused = render(song)
        assertEquals(View.VISIBLE, focused.findViewById<View>(R.id.projection_widget_music).visibility)
        assertEquals(View.GONE, focused.findViewById<View>(R.id.projection_widget_status_panel).visibility)
        assertEquals(View.GONE, focused.findViewById<View>(R.id.projection_widget_artwork).visibility)
        val navigation = render(song.copy(navigation = NavigationGuidance(NavigationManeuver.TURN_RIGHT,
            nextRoad = "Road", distanceToNextManeuverMeters = 300)))
        assertEquals(View.VISIBLE, navigation.findViewById<View>(R.id.projection_widget_navigation_panel).visibility)
        assertEquals(View.VISIBLE, navigation.findViewById<View>(R.id.projection_widget_music_compact).visibility)
        assertEquals(View.GONE, navigation.findViewById<View>(R.id.projection_widget_music).visibility)
        assertEquals(View.GONE, navigation.findViewById<View>(R.id.projection_widget_status_panel).visibility)
        val quiet = render(ProjectionWidgetState(HostConnectionPhase.CONNECTED))
        assertEquals(View.VISIBLE, quiet.findViewById<View>(R.id.projection_widget_status_panel).visibility)
        assertEquals(context.getString(R.string.projection_widget_return_hint), quiet.text(R.id.projection_widget_detail))
    }

    @Test
    fun ordinaryDirectionIconsDoNotRepeatTheirNamesAsVisibleText() {
        val maneuvers = listOf(NavigationManeuver.STRAIGHT, NavigationManeuver.TURN_LEFT, NavigationManeuver.TURN_RIGHT,
            NavigationManeuver.SLIGHT_LEFT, NavigationManeuver.SLIGHT_RIGHT,
            NavigationManeuver.SHARP_LEFT, NavigationManeuver.SHARP_RIGHT,
            NavigationManeuver.U_TURN_LEFT, NavigationManeuver.U_TURN_RIGHT, NavigationManeuver.KEEP_DIRECTION)
        for (maneuver in maneuvers) {
            val view = render(ProjectionWidgetState(HostConnectionPhase.CONNECTED,
                navigation = NavigationGuidance(maneuver, nextRoad = "Road", distanceToNextManeuverMeters = 300)))
            assertEquals(View.GONE, view.findViewById<View>(R.id.projection_widget_navigation).visibility)
            assertEquals("", view.text(R.id.projection_widget_navigation))
            assertEquals("300 m", view.text(R.id.projection_widget_distance))
            assertEquals("Road", view.text(R.id.projection_widget_road))
            assertNotNull(view.findViewById<ImageView>(R.id.projection_widget_navigation_icon).drawable)
            assertTrue(view.contentDescription.toString().contains("300 m"))
        }
    }

    @Test
    @Config(sdk = [28])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun artworkIsDownsampledReusedForPositionUpdatesAndClearedOnStop() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidgets(ProjectionWidgetProvider::class.java, R.layout.projection_widget, 1)[0]
        val ui = HostUiState(false, false, false, testProjectionSettings(), HostConnectionUiState(phase = HostConnectionPhase.CONNECTED))
        ProjectionWidgetProvider.publish(context, ui)
        val encoded = sampleArtwork(640, 320)
        val song = ProjectionNowPlaying(title = "Track", status = ProjectionPlaybackStatus.PLAYING, artwork = encoded)
        ProjectionWidgetProvider.publishMedia(context, song)
        val view = shadowOf(manager).getViewFor(id)
        val image = view.findViewById<ImageView>(R.id.projection_widget_artwork)
        assertEquals(View.VISIBLE, image.visibility)
        val bitmap = (image.drawable as BitmapDrawable).bitmap
        assertEquals(192, bitmap.width)
        assertEquals(96, bitmap.height)
        ProjectionWidgetProvider.publishMedia(context, song.copy(elapsedMillis = 1_000))
        assertSame(view, shadowOf(manager).getViewFor(id))
        ProjectionWidgetProvider.publishMedia(context, song.copy(artwork = "not an image".toByteArray()))
        val invalid = shadowOf(manager).getViewFor(id)
        assertEquals(View.GONE, invalid.findViewById<View>(R.id.projection_widget_artwork).visibility)
        assertEquals("Track", invalid.text(R.id.projection_widget_song_title))
        ProjectionWidgetProvider.publishMedia(context, song.copy(status = ProjectionPlaybackStatus.STOPPED))
        assertEquals(View.GONE, shadowOf(manager).getViewFor(id).findViewById<View>(R.id.projection_widget_music).visibility)
        val cleared = shadowOf(manager).getViewFor(id).findViewById<ImageView>(R.id.projection_widget_artwork).drawable as BitmapDrawable
        assertNull(cleared.bitmap)
    }

    @Test
    @Config(sdk = [28], qualifiers = "sw720dp-w1920dp-h590dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideCardArtworkMusicAndAllManeuversStayAboveTheFixedDisconnectRegion() {
        val artwork = requireNotNull(decodeProjectionWidgetArtwork(sampleArtwork(192, 192)))
        for (locale in listOf(Locale.ENGLISH, Locale.SIMPLIFIED_CHINESE)) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(locale) })
            for (maneuver in listOf<NavigationManeuver?>(null) + NavigationManeuver.entries) {
                val state = ProjectionWidgetState(HostConnectionPhase.CONNECTED, identity = "CarPlay · Wireless",
                    canDisconnect = true, songTitle = "Track", songArtist = "Artist", artwork = artwork,
                    navigation = maneuver?.let { NavigationGuidance(it, roundaboutExit = 12, nextRoad = "Road", distanceToNextManeuverMeters = 1_500) })
                val view = ProjectionWidgetProvider.views(localized, state).apply(localized, FrameLayout(localized))
                layout(view, 480, 590)
                val action = boundsIn(view, view.findViewById(R.id.projection_widget_disconnect))
                val content = boundsIn(view, view.findViewById(R.id.projection_widget_content))
                assertTrue(action.height() >= 44)
                for (text in visibleTextViews(view)) {
                    val bounds = boundsIn(view, text)
                    assertTrue("$locale $maneuver ${text.text}: $bounds / $action", bounds.top >= 0 && bounds.bottom <= 590)
                    if (text.id != R.id.projection_widget_disconnect_label && text.id != R.id.projection_widget_identity) {
                        assertTrue("$locale $maneuver ${text.text}: $bounds / $content", bounds.top >= content.top && bounds.bottom <= content.bottom)
                        assertTrue(bounds.bottom <= action.top)
                    }
                    for (line in 0 until text.lineCount) assertEquals("$locale $maneuver ${text.text}", 0, text.layout.getEllipsisCount(line))
                    assertEquals(text.text.length, text.layout.getLineEnd(text.lineCount - 1))
                }
                val image = view.findViewById<ImageView>(if (maneuver == null) R.id.projection_widget_artwork else R.id.projection_widget_artwork_compact)
                val cover = boundsIn(view, image)
                assertTrue("$locale $maneuver cover $cover / $content", cover.top >= content.top && cover.bottom <= content.bottom)
            }
        }
    }

    private fun sampleArtwork(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }

    private fun visibleIn(root: View, child: View): Boolean {
        var view = child
        while (true) {
            if (view.visibility != View.VISIBLE) return false
            if (view === root) return true
            view = view.parent as? View ?: return false
        }
    }

    private fun visibleTextViews(root: View): List<TextView> {
        if (root.visibility != View.VISIBLE) return emptyList()
        if (root is TextView) return listOf(root)
        if (root !is android.view.ViewGroup) return emptyList()
        return (0 until root.childCount).flatMap { visibleTextViews(root.getChildAt(it)) }
    }

    private fun boundsIn(root: View, child: View): Rect = Rect().also {
        child.getDrawingRect(it)
        (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(child, it)
    }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun tap(view: View, x: Float, y: Float) {
        val time = SystemClock.uptimeMillis()
        for ((action, offset) in listOf(MotionEvent.ACTION_DOWN to 0, MotionEvent.ACTION_UP to 20)) {
            val event = MotionEvent.obtain(time, time + offset, action, x, y, 0)
            try { assertTrue(view.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun render(state: ProjectionWidgetState): View =
        ProjectionWidgetProvider.views(context, state).apply(context, FrameLayout(context))

    private fun View.text(id: Int): String = findViewById<TextView>(id).text.toString()
}
