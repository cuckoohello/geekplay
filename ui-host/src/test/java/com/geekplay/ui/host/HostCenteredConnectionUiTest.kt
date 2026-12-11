package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostCenteredConnectionUiTest {
    private val sizes = listOf(1920 to 720, 1920 to 647, 1920 to 590, 1280 to 720, 800 to 480, 640 to 360, 360 to 640, 320 to 640)

    @Test
    fun everyConnectionStageKeepsItsTextAndDisconnectActionInsideTheVisibleViewport() {
        for ((width, height) in sizes) {
            val context = sizedContext(width, height)
            val commands = mutableListOf<HostConnectionCommand>()
            val home = GeekPlayWaitingUi(context, onOpenSettings = {}, onConnectionCommand = commands::add)
            for (protocol in listOf("carplay", "carlife")) {
                for (step in HostConnectionStep.entries) {
                    home.render(state(protocol, HostConnectionPhase.CONNECTING, step))
                    home.view.layoutAt(width, height)
                    assertFalse(home.view.tagged(HOST_PROTOCOL_SELECTOR_TAG).effectivelyVisible())
                    assertFalse(home.view.tagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
                    val title = home.view.descendants().filterIsInstance<TextView>().single { it.text == "Preparing network" }
                    assertFullyVisible(title, home.view)
                    assertEquals(width / 2f, title.boundsIn(home.view).exactCenterX(), 1f)
                    val cancel = home.view.visibleButtons().single()
                    assertEquals(context.getString(R.string.host_ui_cancel_connection), cancel.text)
                    assertFullyVisible(cancel, home.view)
                    assertEquals(context.dp(if (height == 360) 28 else 44), height - cancel.boundsIn(home.view).bottom)
                    cancel.performClick()
                    assertEquals(HostConnectionCommand.Disconnect, commands.last())
                    assertTrue(home.view.descendants().filterIsInstance<Spinner>().none { it.effectivelyVisible() })
                    assertTrue(home.view.descendants().filterIsInstance<TextView>().none {
                        it.effectivelyVisible() && it.text == context.getString(R.string.host_ui_usb_start_hint)
                    })
                }
            }
            home.close()
        }
    }

    @Test
    fun failureKeepsRetryAndDisconnectFullyVisibleIncludingAfterRotation() {
        var retries = 0
        val commands = mutableListOf<HostConnectionCommand>()
        val home = GeekPlayWaitingUi(sizedContext(1920, 720), onOpenSettings = {}, onRetryConnection = { retries++ }, onConnectionCommand = commands::add)
        for ((width, height) in sizes) {
            val base = state("carplay", HostConnectionPhase.FAILED, HostConnectionStep.AUTHENTICATION)
            home.render(base.copy(connection = base.connection.copy(
                status = "Connection denied. Unlock the phone and retry.",
                retryAvailable = true,
                problem = ProjectionProblem(ProtocolId("carplay"), ProjectionProblemCategory.PERMISSION,
                    "phone.locked", RequiredUserAction.UNLOCK_PHONE, true),
            )))
            home.view.layoutAt(width, height)
            assertFalse(home.view.tagged(HOST_PROTOCOL_SELECTOR_TAG).effectivelyVisible())
            val buttons = home.view.visibleButtons()
            assertEquals(2, buttons.size)
            buttons.forEach { assertFullyVisible(it, home.view) }
            buttons.single { it.text == home.view.context.getString(R.string.host_ui_retry_connection) }.performClick()
            buttons.single { it.text == home.view.context.getString(R.string.host_settings_disconnect) }.performClick()
            assertEquals(HostConnectionCommand.Disconnect, commands.last())
        }
        assertEquals(sizes.size, retries)
        home.close()
    }

    @Test
    fun anAttachedWiredSessionDoesNotRenderAnIdleUsbWaitingHint() {
        val context = sizedContext(1920, 720)
        val home = GeekPlayWaitingUi(context, onOpenSettings = {})
        val base = state("carplay", HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK)
        home.render(base.copy(connection = base.connection.copy(
            activeMethod = ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("usb")),
        )))
        home.view.layoutAt(1920, 720)
        val visibleText = home.view.descendants().filterIsInstance<TextView>().filter { it.effectivelyVisible() }.map { it.text.toString() }.toList()
        assertTrue(visibleText.contains("Preparing network"))
        assertFalse(visibleText.contains(context.getString(R.string.host_ui_waiting_for_usb)))
        assertFalse(visibleText.contains(context.getString(R.string.host_ui_usb_start_hint)))
        assertFalse(home.view.tagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
        home.close()
    }

    @Test
    fun stoppingDoesNotKeepAnOldConnectRetryOrDeviceSelectionControl() {
        val context = sizedContext(1920, 720)
        val home = GeekPlayWaitingUi(context, onOpenSettings = {})
        val base = state("carlife", HostConnectionPhase.STOPPING, HostConnectionStep.NETWORK)
        home.render(base.copy(connection = base.connection.copy(retryAvailable = true)))
        home.view.layoutAt(1920, 720)
        assertFalse(home.view.tagged(HOST_PROTOCOL_SELECTOR_TAG).effectivelyVisible())
        val stopping = home.view.visibleButtons().single()
        assertEquals(context.getString(R.string.host_ui_disconnecting), stopping.text)
        assertFalse(stopping.isEnabled)
        assertTrue(home.view.descendants().filterIsInstance<TextView>().any {
            it.effectivelyVisible() && it.text == context.getString(R.string.host_ui_disconnect_title)
        })
        assertTrue(home.view.descendants().filterIsInstance<Spinner>().none { it.effectivelyVisible() })
        home.close()
    }

    @Test
    fun stoppingKeepsTheHeadlineInTheConnectionPositionWithoutFakeProgress() {
        val context = sizedContext(1920, 720)
        val home = GeekPlayWaitingUi(context, onOpenSettings = {})
        for (height in listOf(720, 647)) {
            home.render(state("carlife", HostConnectionPhase.CONNECTING, HostConnectionStep.NETWORK))
            home.view.layoutAt(1920, height)
            val connecting = home.view.descendants().filterIsInstance<TextView>().single { it.text == "Preparing network" }
            val y = connecting.boundsIn(home.view).exactCenterY()
            val before = home.view.tagged(HOST_CONNECTION_SESSION_TAG).descendants().joinToString { "${it.javaClass.simpleName}:${(it as? TextView)?.text}=${it.width}x${it.height}" }
            home.render(state("carlife", HostConnectionPhase.STOPPING, null))
            home.view.layoutAt(1920, height)
            val stopping = home.view.descendants().filterIsInstance<TextView>().single {
                it.text == context.getString(R.string.host_ui_cancel_connection_title)
            }
            val after = home.view.tagged(HOST_CONNECTION_SESSION_TAG).descendants().joinToString { "${it.javaClass.simpleName}:${(it as? TextView)?.text}=${it.width}x${it.height}" }
            assertEquals("Before: $before\nAfter: $after", y, stopping.boundsIn(home.view).exactCenterY(), 1f)
            val canceling = home.view.visibleButtons().single()
            assertFalse(canceling.isEnabled)
            assertEquals(context.getString(R.string.host_ui_canceling_connection), canceling.text)
            assertTrue(home.view.descendants().filterIsInstance<TextView>().none {
                it.effectivelyVisible() && it.text == context.getString(R.string.host_ui_step_network)
            })
        }
        home.close()
    }

    @Test
    fun idleSinglePhoneNeedsNoPickerAndTheTwoPathActionsShareOneBaseline() {
        for ((width, height) in sizes) {
            val context = sizedContext(width, height)
            val commands = mutableListOf<HostConnectionCommand>()
            val home = GeekPlayWaitingUi(context, onOpenSettings = {}, onConnectionCommand = commands::add)
            home.render(state("carlife", HostConnectionPhase.IDLE, null))
            home.view.layoutAt(width, height)
            assertTrue(home.view.tagged(HOST_PROTOCOL_SELECTOR_TAG).effectivelyVisible())
            assertTrue(home.view.descendants().none { it is Spinner && it.tag == HOST_CANDIDATE_DROPDOWN_TAG })
            val connect = home.view.visibleButtons().single { it.text == context.getString(R.string.host_ui_connect_now) }
            assertFullyVisible(connect, home.view)
            val path = home.view.tagged(HOST_WIRELESS_PATH_CARD_TAG)
            assertEquals(path.boundsIn(home.view).exactCenterX(), connect.boundsIn(home.view).exactCenterX(), 1f)
            if (width > height && width >= 600) {
                val hint = home.view.descendants().filterIsInstance<TextView>().single { it.text == context.getString(R.string.host_ui_usb_start_hint) }
                assertEquals(1, hint.lineCount)
                assertEquals(connect.boundsIn(home.view).exactCenterY(), hint.boundsIn(home.view).exactCenterY(), 1f)
            }
            connect.performClick()
            assertEquals(HostConnectionCommand.Start(method(ProtocolId("carlife")), "phone"), commands.single())
            home.close()
        }
    }

    private fun state(protocol: String, phase: HostConnectionPhase, step: HostConnectionStep?): HostUiState {
        val selected = ProtocolId(protocol)
        val protocols = listOf(ProtocolId("carplay"), ProtocolId("carlife"))
        return HostUiState(false, false, false,
            projection = testProjectionSettings(selectedProtocol = selected,
                selectedMethodByProtocol = protocols.associateWith { ConnectionMethodId("wireless") }),
            connection = HostConnectionUiState(
                phase = phase, status = "Preparing network", step = step,
                activeMethod = method(selected).takeUnless { phase == HostConnectionPhase.IDLE },
                connectEnabled = phase == HostConnectionPhase.IDLE,
                disconnectEnabled = phase != HostConnectionPhase.IDLE,
                capabilities = protocols.flatMap { p -> listOf(
                    testHostConnectionCapability(p, ConnectionMethodKind.USB, true),
                    testHostConnectionCapability(p, ConnectionMethodKind.WIRELESS, true),
                ) },
                discovery = HostConnectionDiscoveryUiState(candidates = listOf(
                    HostWirelessProjectionCandidate("phone", "Driver phone", "Paired", method(selected)),
                )),
            ),
        )
    }

    @Test
    fun cachedPhoneDoesNotReplaceThePermissionRequestWithAReadyMessage() {
        val context = sizedContext(1280, 720)
        val commands = mutableListOf<HostConnectionCommand>()
        val home = GeekPlayWaitingUi(context, onOpenSettings = {}, onConnectionCommand = commands::add)
        val base = state("carlife", HostConnectionPhase.IDLE, null)
        home.render(base.copy(connection = base.connection.copy(
            discovery = base.connection.discovery.copy(permissionRequiredMethods = setOf(method(ProtocolId("carlife")))),
        )))
        home.view.layoutAt(1280, 720)
        val permission = context.getString(R.string.host_ui_action_grant_permission)
        val title = home.view.descendants().filterIsInstance<TextView>().first { it.text == permission }
        assertFullyVisible(title, home.view)
        assertTrue(home.view.descendants().filterIsInstance<TextView>().none {
            it.effectivelyVisible() && it.text == context.getString(R.string.host_ui_ready_to_connect)
        })
        home.view.visibleButtons().single { it.text == context.getString(R.string.host_ui_grant_permission) }.performClick()
        assertEquals(HostConnectionCommand.RefreshCandidates(method(ProtocolId("carlife"))), commands.single())
        home.close()
    }

    @Test
    fun usbOnlyProtocolKeepsItsSpecificFailureAndActionInTheWiredPath() {
        val context = sizedContext(1280, 720)
        var retries = 0
        val home = GeekPlayWaitingUi(context, onOpenSettings = {}, onRetryConnection = { retries++ })
        val protocol = ProtocolId("usb-only")
        val capability = testHostConnectionCapability(protocol, ConnectionMethodKind.USB, false,
            unavailableReason = "This receiver cannot access the USB port")
        val base = HostUiState(false, false, false,
            projection = testProjectionSettings(selectedProtocol = protocol,
                selectedMethodByProtocol = mapOf(protocol to capability.methodKey.method)),
            connection = HostConnectionUiState(capabilities = listOf(capability)),
        )
        home.render(base)
        home.view.layoutAt(1280, 720)
        val reason = home.view.tagged(HOST_WIRED_PATH_CARD_TAG).descendants().filterIsInstance<TextView>()
            .single { it.text == capability.unavailableReason }
        assertFullyVisible(reason, home.view)
        assertFalse(home.view.tagged(HOST_WIRELESS_PATH_CARD_TAG).effectivelyVisible())
        home.render(base.copy(connection = base.connection.copy(retryAvailable = true)))
        home.view.layoutAt(1280, 720)
        val retry = home.view.visibleButtons().single()
        assertFullyVisible(retry, home.view)
        val wired = home.view.tagged(HOST_WIRED_PATH_CARD_TAG)
        assertTrue(generateSequence(retry as View) { it.parent as? View }.any { it === wired })
        retry.performClick()
        assertEquals(1, retries)
        home.close()
    }

    private fun method(protocol: ProtocolId) = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
    private fun sizedContext(width: Int, height: Int): Context {
        val context: Context = RuntimeEnvironment.getApplication()
        val configuration = Configuration(context.resources.configuration).apply {
            densityDpi = DisplayMetrics.DENSITY_DEFAULT
            screenWidthDp = width
            screenHeightDp = height
        }
        return context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
    }
    private fun assertFullyVisible(view: View, root: View) {
        val actual = Rect()
        assertTrue("${(view as? TextView)?.text}: no visible area", view.getGlobalVisibleRect(actual))
        assertEquals("${(view as? TextView)?.text}: clipped", view.boundsIn(root), actual)
    }
    private fun View.layoutAt(width: Int, height: Int) {
        repeat(2) {
            measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            layout(0, 0, width, height)
        }
    }
    private fun View.effectivelyVisible(): Boolean = visibility == View.VISIBLE && ((parent as? View)?.effectivelyVisible() ?: true)
    private fun View.visibleButtons() = descendants().filterIsInstance<Button>().filter { it.effectivelyVisible() }.toList()
    private fun View.tagged(tag: String) = descendants().first { it.tag == tag }
    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }
    private fun View.boundsIn(root: View): Rect = Rect().also {
        getDrawingRect(it)
        (root as ViewGroup).offsetDescendantRectToMyCoords(this, it)
    }
}
