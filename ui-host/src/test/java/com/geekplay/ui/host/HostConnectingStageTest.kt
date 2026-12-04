package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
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
    fun connectionActionsShareTheSameRowAboveTheNativeBottomBar() {
        val width = 1_920
        // E01 reserves 50 px above and 80 px below the app window.
        val height = 590
        val waiting = home(width, height)
        val connecting = state(HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        fun action(label: Int) = waiting.view.descendants().single {
            it.effectivelyVisible() && it.contentDescription == context.getString(label)
        }
        waiting.render(connecting)
        waiting.view.layoutAt(width, height)
        val cancel = action(R.string.host_ui_cancel_connection).boundsIn(waiting.view)
        assertEquals(height - 28, cancel.bottom)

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

    private fun home(width: Int, height: Int): GeekPlayWaitingUi {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = DisplayMetrics.DENSITY_DEFAULT
        configuration.screenWidthDp = width
        configuration.screenHeightDp = height
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayWaitingUi(sized, onOpenSettings = {})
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
