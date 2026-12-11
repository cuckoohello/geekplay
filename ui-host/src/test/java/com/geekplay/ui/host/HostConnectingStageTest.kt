package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.RequiredUserAction
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A connection attempt owns its own progress presentation.
 *
 * The home screen shows the two symmetric connection paths while idle. Once an attempt starts, the
 * attempt replaces the parallel paths with four compact user-visible stages, so the user
 * never has to read protocol internals to know where the connection stopped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostConnectingStageTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun connectingShowsTheFourStagesAndHidesTheParallelPaths() {
        val waiting = home(1_920, 720)
        waiting.render(state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK))
        waiting.view.layoutAt(1_920, 720)

        val labels = stageLabels(waiting.view)
        assertEquals(
            listOf(
                context.getString(R.string.host_ui_step_device),
                context.getString(R.string.host_ui_step_network),
                context.getString(R.string.host_ui_step_authentication),
                context.getString(R.string.host_ui_step_starting),
            ),
            labels,
        )
        assertFalse("an attempt must not compete with the idle wired path",
            waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
        waiting.close()
    }

    @Test
    fun rotationRecoveryUsesTheSameBottomActionAndReportsWhenItIsWaitingForAFrame() {
        val waiting = home(640, 360)
        val connecting = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        fun show(value: String) = waiting.view.descendants().filterIsInstance<TextView>().single {
            it.effectivelyVisible() && it.text == value
        }
        for ((width, height) in listOf(640 to 360, 360 to 640)) {
            waiting.render(connecting.copy(connection = connecting.connection.copy(
                displayRecovery = HostDisplayRecoveryStage.RECONNECTING,
            )))
            waiting.view.layoutAt(width, height)
            assertTrue(stageLabels(waiting.view).isEmpty())
            assertTrue(waiting.view.descendants().filterIsInstance<ProgressBar>().single { it.effectivelyVisible() }.isIndeterminate)
            show(context.getString(if (width > height) R.string.host_display_landscape else R.string.host_display_portrait))
            val cancel = show(context.getString(R.string.host_ui_cancel_connection)).boundsIn(waiting.view)
            assertEquals(height - if (width > height) 28 else 44, cancel.bottom)

            waiting.render(connecting.copy(connection = connecting.connection.copy(
                displayRecovery = HostDisplayRecoveryStage.WAITING_FOR_FRAME,
            )))
            waiting.view.layoutAt(width, height)
            show(context.getString(R.string.host_display_waiting_frame))
            assertEquals(cancel, show(context.getString(R.string.host_ui_cancel_connection)).boundsIn(waiting.view))
        }
        waiting.close()
    }

    @Test
    fun rotationFailureStopsProgressAndOffersRetryAndDiagnostics() {
        var retries = 0
        var checks = 0
        val waiting = HostConnectionHomeUi(
            context = context, productDisplayName = "GeekPlay", palette = geekPlayHostPalette(dark = true),
            onOpenSettings = {}, onRetryConnection = { retries++ }, onConnectionCommand = {},
            onOpenHeadUnitCheck = { checks++ },
        )
        val failure = state(HostConnectionPhase.FAILED, null, needsAttention = true)
        waiting.render(failure.copy(connection = failure.connection.copy(
            displayRecovery = HostDisplayRecoveryStage.FAILED,
            detail = context.getString(R.string.host_display_frame_timeout),
        )))
        waiting.view.layoutAt(360, 640)
        val texts = waiting.view.descendants().filterIsInstance<TextView>().filter { it.effectivelyVisible() }.toList()
        assertTrue(texts.any { it.text == context.getString(R.string.host_display_recovery_failed) })
        assertTrue(texts.any { it.text == context.getString(R.string.host_display_frame_timeout) })
        assertTrue(waiting.view.descendants().filterIsInstance<ProgressBar>().none { it.effectivelyVisible() })
        texts.single { it.text == context.getString(R.string.host_ui_retry_connection) }.performClick()
        diagnosticActions(waiting.view).single().performClick()
        assertEquals(1, retries)
        assertEquals(1, checks)
        waiting.close()
    }

    @Test
    fun waitingForWifiShowsSetupAndCancelInsteadOfProgress() {
        val setup = mutableListOf<HostConnectionSetupAction>()
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting = GeekPlayWaitingUi(context, onOpenSettings = {}, onSetupAction = { setup += it },
            onConnectionCommand = { commands += it })
        val connecting = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        waiting.render(connecting.copy(connection = connecting.connection.copy(
            requiredSetupAction = HostConnectionSetupAction.OPEN_WIFI_SETTINGS,
        )))
        waiting.view.layoutAt(598, 336)
        fun visibleText(id: Int) = waiting.view.descendants().filterIsInstance<TextView>()
            .filter { it.effectivelyVisible() && it.text == context.getString(id) }.toList()
        assertTrue(stageLabels(waiting.view).isEmpty())
        assertTrue(visibleText(R.string.host_ui_connection_waiting_help).isEmpty())
        assertEquals(1, visibleText(R.string.host_ui_wifi_direct_prerequisite_help).size)
        visibleText(R.string.host_ui_open_wifi_settings).single().performClick()
        visibleText(R.string.host_ui_cancel_connection).single().performClick()
        assertEquals(listOf(HostConnectionSetupAction.OPEN_WIFI_SETTINGS), setup)
        assertEquals(listOf(HostConnectionCommand.Disconnect), commands)

        waiting.render(connecting)
        waiting.view.layoutAt(598, 336)
        assertTrue(visibleText(R.string.host_ui_open_wifi_settings).isEmpty())
        assertEquals(stageLabelTexts(), stageLabels(waiting.view))
        waiting.close()
    }

    @Test
    fun manualHotspotPromptOffersSettingsConfirmationAndCancelWithoutProgress() {
        val setup = mutableListOf<HostConnectionSetupAction>()
        val commands = mutableListOf<HostConnectionCommand>()
        var confirmed = 0
        val waiting = GeekPlayWaitingUi(context, onOpenSettings = {}, onSetupAction = { setup += it },
            onRetryConnection = { confirmed++ }, onConnectionCommand = { commands += it })
        val connecting = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        waiting.render(connecting.copy(connection = connecting.connection.copy(
            requiredSetupAction = HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS,
        )))
        waiting.view.layoutAt(598, 336)
        fun visibleText(id: Int) = waiting.view.descendants().filterIsInstance<TextView>()
            .filter { it.effectivelyVisible() && it.text == context.getString(id) }.toList()
        assertTrue(stageLabels(waiting.view).isEmpty())
        assertTrue(visibleText(R.string.host_ui_connection_waiting_help).isEmpty())
        assertEquals(1, visibleText(R.string.host_ui_manual_hotspot_prerequisite_help).size)
        visibleText(R.string.host_ui_open_hotspot_settings).single().performClick()
        visibleText(R.string.host_ui_hotspot_continue).single().performClick()
        visibleText(R.string.host_ui_cancel_connection).single().performClick()
        assertEquals(listOf(HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS), setup)
        assertEquals(1, confirmed)
        assertEquals(listOf(HostConnectionCommand.Disconnect), commands)

        waiting.render(connecting)
        waiting.view.layoutAt(598, 336)
        assertTrue(visibleText(R.string.host_ui_hotspot_continue).isEmpty())
        assertEquals(stageLabelTexts(), stageLabels(waiting.view))
        waiting.close()
    }

    @Test
    fun aNetworkTimeoutOffersGuidanceAndOneDiagnosticActionWithOrWithoutDisconnect() {
        var retries = 0
        var checks = 0
        val waiting = HostConnectionHomeUi(
            context = context, productDisplayName = "GeekPlay", palette = geekPlayHostPalette(dark = true),
            onOpenSettings = {}, onRetryConnection = { retries++ }, onConnectionCommand = {},
            onOpenHeadUnitCheck = { checks++ },
        )
        val failure = state(HostConnectionPhase.FAILED, HostConnectionStep.NETWORK, needsAttention = true)
        listOf(false, true).forEachIndexed { index, disconnectEnabled ->
            waiting.render(failure.copy(connection = failure.connection.copy(
                status = "Network preparation timed out",
                disconnectEnabled = disconnectEnabled,
                problem = ProjectionProblem(ProtocolId("carplay"), ProjectionProblemCategory.NETWORK,
                    "network.prepare-timeout", RequiredUserAction.ENABLE_WIFI, retryable = true),
            )))
            waiting.view.layoutAt(598, 336)
            val texts = waiting.view.descendants().filterIsInstance<TextView>()
                .filter { it.effectivelyVisible() }.map { it.text }.toList()
            assertTrue("Network preparation timed out" in texts)
            assertTrue(context.getString(R.string.host_ui_action_enable_wifi) in texts)
            assertEquals(stageLabelTexts(), stageLabels(waiting.view))
            assertEquals("rendering a timeout does not open diagnostics", index, checks)
            val actions = waiting.view.descendants().filter { it.effectivelyVisible() && it.isClickable }.toList()
            assertEquals(disconnectEnabled, actions.any { it.contentDescription == context.getString(R.string.host_settings_disconnect) })
            actions.single { it.contentDescription == context.getString(R.string.host_ui_retry_connection) }.performClick()
            val check = diagnosticActions(waiting.view).single()
            assertTrue(check.contentDescription == context.getString(R.string.host_check_view_diagnostics) ||
                (check as? TextView)?.text == context.getString(R.string.host_check_view_diagnostics))
            check.performClick()
        }
        assertEquals(2, retries)
        assertEquals(2, checks)
        waiting.close()
    }

    @Test
    fun afterConnectionDiagnosticsAreAvailableOnlyFromTheVisibleConnectionStatus() {
        var checks = 0
        val waiting = HostConnectionHomeUi(
            context = context, productDisplayName = "GeekPlay", palette = geekPlayHostPalette(dark = true),
            onOpenSettings = {}, onRetryConnection = {}, onConnectionCommand = {},
            onOpenHeadUnitCheck = { checks++ },
        )
        val attempt = state(HostConnectionPhase.CONNECTING, HostConnectionStep.STARTING)
        val connected = state(HostConnectionPhase.CONNECTED, step = null).let {
            it.copy(connection = it.connection.copy(returnToProjectionEnabled = true))
        }
        listOf(attempt, connected, connected.copy(connectionStatusOpen = true), connected).forEach { state ->
            waiting.render(state)
            waiting.view.layoutAt(598, 336)
            val actions = diagnosticActions(waiting.view)
            if (state.connectionStatusOpen) {
                assertEquals(0, checks)
                actions.single().performClick()
            } else {
                assertTrue(actions.isEmpty())
            }
        }
        assertEquals(1, checks)
        waiting.close()
    }

    @Test
    fun connectionActionsShareTheSameRowAboveTheNativeBottomBar() {
        val width = 1_920
        // E01 reserves 50 px above and 80 px below the app window.
        val height = 590
        val waiting = home(width, height, HostHomeStyle.VEHICLE)
        val connecting = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        fun action(label: Int) = waiting.view.descendants().single {
            it.effectivelyVisible() && it.contentDescription == context.getString(label)
        }
        waiting.render(connecting)
        waiting.view.layoutAt(width, height)
        val cancel = action(R.string.host_ui_cancel_connection).boundsIn(waiting.view)
        assertEquals(height - 60, cancel.bottom)

        waiting.render(connecting.copy(connection = connecting.connection.copy(
            phase = HostConnectionPhase.STOPPING, disconnectEnabled = false,
        )))
        waiting.view.layoutAt(width, height)
        val canceling = action(R.string.host_ui_canceling_connection)
        assertFalse(canceling.isEnabled)
        assertEquals(cancel, canceling.boundsIn(waiting.view))

        val connected = connecting.copy(connectionStatusOpen = true, connection = connecting.connection.copy(
            phase = HostConnectionPhase.CONNECTED, returnToProjectionEnabled = true, step = null,
        ))
        waiting.render(connected)
        waiting.view.layoutAt(width, height)
        val resume = action(R.string.host_ui_return_to_projection).boundsIn(waiting.view)
        val disconnect = action(R.string.host_settings_disconnect).boundsIn(waiting.view)
        assertEquals(cancel.top, resume.top)
        assertEquals(cancel.top, disconnect.top)
        assertEquals(cancel.bottom, resume.bottom)
        assertEquals(cancel.bottom, disconnect.bottom)
        assertTrue(resume.right < disconnect.left)

        waiting.render(connected.copy(connection = connected.connection.copy(
            phase = HostConnectionPhase.STOPPING, disconnectEnabled = false, returnToProjectionEnabled = false,
        )))
        waiting.view.layoutAt(width, height)
        val disconnecting = action(R.string.host_ui_disconnecting)
        assertFalse(disconnecting.isEnabled)
        assertEquals(disconnect, disconnecting.boundsIn(waiting.view))
        waiting.close()
    }

    @Test
    fun theActiveStageAdvancesWithoutInventingAPercentage() {
        HostConnectionStep.entries.forEach { step ->
            val stages = hostConnectionStages(context, step, false)
            assertEquals(4, stages.size)
            assertEquals(step.ordinal, stages.indexOfFirst { it.state == HostConnectionStage.State.ACTIVE })
            assertTrue(stages.take(step.ordinal).all { it.state == HostConnectionStage.State.DONE })
            assertTrue(stages.drop(step.ordinal + 1).all { it.state == HostConnectionStage.State.PENDING })
        }
    }

    @Test
    fun anAttemptWithoutAReportedStepDoesNotInventOne() {
        val waiting = home(1_920, 720)
        val known = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        waiting.render(known)
        waiting.view.layoutAt(1_920, 720)
        assertEquals(4, stageLabels(waiting.view).size)

        waiting.render(state(HostConnectionPhase.FAILED, step = null, needsAttention = true))
        assertTrue(stageLabels(waiting.view).isEmpty())
        assertFalse(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
        waiting.close()
    }

    @Test
    fun aWiredAttemptShowsItsTransportInAnOrdinaryLandscapeWindow() {
        val waiting = home(1_280, 720)
        val base = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        val wired = testHostConnectionCapability(
            protocol = ProtocolId("carplay"),
            kind = ConnectionMethodKind.USB,
            available = true,
            connectionDisplayName = "CarPlay over USB",
        )
        waiting.render(base.copy(connection = base.connection.copy(
            activeMethod = wired.methodKey,
            capabilities = base.connection.capabilities + wired,
        )))
        waiting.view.layoutAt(1_280, 720)

        assertFalse(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
        val activeCard = waiting.view.findTagged(HOST_CONNECTION_SESSION_TAG)
        assertTrue(activeCard.descendants().any { it.contentDescription == "CarPlay over USB" })
        assertTrue(activeCard.descendants().none {
            it.contentDescription == context.getString(R.string.host_ui_wireless_connection)
        })
        waiting.close()
    }

    @Test
    fun aFailedAttemptMarksTheActiveStageInsteadOfLookingIdle() {
        val waiting = home(1_920, 720)
        waiting.render(
            state(
                phase = HostConnectionPhase.FAILED,
                step = HostConnectionStep.AUTHENTICATION,
                needsAttention = true,
            ),
        )
        waiting.view.layoutAt(1_920, 720)

        val stages = hostConnectionStages(
            context = context,
            step = HostConnectionStep.AUTHENTICATION,
            failed = true,
        )
        assertEquals(HostConnectionStage.State.DONE, stages[0].state)
        assertEquals(HostConnectionStage.State.DONE, stages[1].state)
        assertEquals(HostConnectionStage.State.FAILED, stages[2].state)
        assertEquals(HostConnectionStage.State.PENDING, stages[3].state)
        assertEquals(4, stageLabels(waiting.view).size)
        waiting.close()
    }

    @Test
    fun theAttemptBlockFitsAPhoneWindowWithoutOverlap() {
        listOf(
            1_080 to 1_920, // 360x640dp at 3x
            1_920 to 1_080, // 640x360dp at 3x
            800 to 480, // compact head unit
        ).forEach { (width, height) ->
            val waiting = home(width, height)
            waiting.render(state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK))
            waiting.view.layoutAt(width, height)
            // Only the attempt block is checked: the rest of the card list lives in a scroll view
            // and is legitimately clipped at a short window.
            val block = waiting.view.descendants()
                .filterIsInstance<TextView>()
                .filter { it.text.toString() in stageLabelTexts() }
                .toList()
            assertTrue("attempt block must be present", block.size == 4)
            block.forEach { label ->
                val bounds = label.boundsIn(waiting.view)
                assertTrue(
                    "label '${label.text}' escapes $width x $height: $bounds",
                    bounds.left >= 0 &&
                        bounds.top >= 0 &&
                        bounds.right <= width &&
                        bounds.bottom <= height,
                )
            }
            waiting.close()
        }
    }

    @Test
    fun anIdleHomeStillShowsOnlyTheTwoSymmetricPaths() {
        val waiting = home(1_920, 720)
        waiting.render(state(HostConnectionPhase.IDLE, HostConnectionStep.DEVICE))
        waiting.view.layoutAt(1_920, 720)

        assertTrue(
            "idle home must not draw attempt progress",
            stageLabels(waiting.view).isEmpty(),
        )
        val wired = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
        val wireless = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        assertEquals(View.VISIBLE, wired.visibility)
        assertEquals(View.VISIBLE, wireless.visibility)
        assertEquals(wired.topIn(waiting.view), wireless.topIn(waiting.view))
        assertEquals(wired.bottomIn(waiting.view), wireless.bottomIn(waiting.view))
        assertTrue(kotlin.math.abs(wired.width - wireless.width) <= 1)
        waiting.close()
    }

    private fun home(width: Int, height: Int, style: HostHomeStyle = HostHomeStyle.HANDHELD): GeekPlayWaitingUi {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = DisplayMetrics.DENSITY_DEFAULT
        configuration.screenWidthDp = width
        configuration.screenHeightDp = height
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayWaitingUi(sized, homeStyle = style, onOpenSettings = {})
    }

    private fun state(
        phase: HostConnectionPhase,
        step: HostConnectionStep?,
        needsAttention: Boolean = false,
    ): HostUiState =
        HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(
                selectedMethodByProtocol = mapOf(
                    com.geekplay.projection.ProtocolId("carplay") to
                        com.geekplay.projection.ConnectionMethodId("wireless"),
                ),
            ),
            connection = HostConnectionUiState(
                phase = phase,
                step = step,
                status = if (needsAttention) "Authentication failed" else "Connecting",
                retryAvailable = needsAttention,
                connectEnabled = phase == HostConnectionPhase.IDLE,
                disconnectEnabled = phase != HostConnectionPhase.IDLE,
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = com.geekplay.projection.ProtocolId("carplay"),
                        kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
                        available = true,
                    ),
                ),
            ),
        )

    private fun stageLabelTexts(): List<String> =
        listOf(
            R.string.host_ui_step_device,
            R.string.host_ui_step_network,
            R.string.host_ui_step_authentication,
            R.string.host_ui_step_starting,
        ).map(context::getString)

    private fun diagnosticActions(view: View): List<View> {
        val labels = listOf(R.string.host_check_title, R.string.host_check_action, R.string.host_check_view_diagnostics)
            .map(context::getString)
        return view.descendants().filter {
            it.effectivelyVisible() && it.isClickable && (it.contentDescription in labels || (it as? TextView)?.text in labels)
        }.toList()
    }

    private fun stageLabels(view: View): List<String> {
        val labels = stageLabelTexts()
        return view.descendants()
            .filterIsInstance<TextView>()
            .filter { it.visibility == View.VISIBLE }
            .map { it.text.toString() }
            .filter { it in labels }
            .toList()
    }

    private fun View.layoutAt(width: Int, height: Int) {
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, width, height)
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, width, height)
    }

    private fun View.effectivelyVisible(): Boolean =
        visibility == View.VISIBLE && ((parent as? View)?.effectivelyVisible() ?: true)

    private fun View.findTagged(tag: String): View =
        descendants().first { it.tag == tag }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) {
                yieldAll(getChildAt(index).descendants())
            }
        }
    }

    private fun View.topIn(ancestor: View): Int = boundsIn(ancestor).top

    private fun View.bottomIn(ancestor: View): Int = boundsIn(ancestor).bottom

    private fun View.boundsIn(ancestor: View): android.graphics.Rect =
        android.graphics.Rect().also { bounds ->
            getDrawingRect(bounds)
            (ancestor as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        }
}
