package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.RequiredUserAction
import com.geekplay.ui.geekplay.GeekPlayWaitingUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The home screen follows the head-unit toolbar grammar at every window size.
 *
 * Brand, protocol choice and settings share one row, so the two symmetric connection paths get the
 * rest of the window. A protocol row of its own is what previously pushed the wireless action below
 * the fold on a 640x360dp landscape.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostHomeToolbarTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun theProtocolChoiceSharesTheToolbarRowWithBrandAndSettings() {
        listOf(360 to 640, 640 to 360, 800 to 480).forEach { (w, h) ->
            val waiting = home(w, h)
            waiting.render(state())
            waiting.view.layoutAt(w, h)

            val brand = waiting.view.descendants()
                .filterIsInstance<TextView>()
                .single { it.text == "GeekPlay" }
            val protocol = waiting.view.findTagged(ProtocolId("carplay").value)
            val alternate = waiting.view.findTagged(ProtocolId("carlife").value) as Button
            assertEquals(1, alternate.lineCount)
            assertEquals(0, alternate.layout.getEllipsisCount(0))
            val settings = waiting.view.descendants()
                .filterIsInstance<ImageButton>()
                .single {
                    it.contentDescription ==
                        context.getString(R.string.host_ui_open_connection_settings)
                }
            val wired = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)

            val brandRow = brand.boundsIn(waiting.view)
            val protocolRow = protocol.boundsIn(waiting.view)
            val settingsRow = settings.boundsIn(waiting.view)
            assertTrue(
                "$w x $h: protocol must sit on the brand's row",
                protocolRow.top < brandRow.bottom && brandRow.top < protocolRow.bottom,
            )
            assertTrue(
                "$w x $h: settings must sit on the protocol's row",
                settingsRow.top < protocolRow.bottom && protocolRow.top < settingsRow.bottom,
            )
            assertTrue(
                "$w x $h: the paths must start below the toolbar",
                wired.boundsIn(waiting.view).top >= maxOf(brandRow.bottom, protocolRow.bottom),
            )
            assertTrue(
                "$w x $h: brand, protocol and settings must not overlap",
                brandRow.right <= protocolRow.left && protocolRow.right <= settingsRow.left,
            )
            waiting.close()
        }
    }

    @Test
    fun narrowToolbarKeepsTheWholeProtocolDropdownVisibleAndSelectable() {
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting = home(320, 640, commands::add)
        waiting.render(state())
        waiting.view.layoutAt(320, 640)
        val dropdown = waiting.view.findTagged(HOST_PROTOCOL_DROPDOWN_TAG) as android.widget.Spinner
        val parent = dropdown.parent as View
        assertEquals(View.VISIBLE, dropdown.visibility)
        val pickerBounds = dropdown.boundsIn(waiting.view)
        val parentBounds = parent.boundsIn(waiting.view)
        assertTrue("dropdown must fit its parent", parentBounds.contains(pickerBounds))
        val label = dropdown.selectedView as TextView
        assertTrue(label.paint.measureText(label.text.toString()) <= label.width - label.paddingLeft - label.paddingRight)
        dropdown.setSelection(1)
        waiting.view.layoutAt(320, 640)
        assertEquals(listOf(HostConnectionCommand.SelectProtocol(ProtocolId("carlife"))), commands)
        waiting.close()
    }

    @Test
    fun aPhoneLandscapePutsBothPathsSideBySideAndKeepsTheActionOnScreen() {
        val waiting = home(640, 360)
        waiting.render(state())
        waiting.view.layoutAt(640, 360)

        val wired = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
        val wireless = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        val action = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single { it.text == context.getString(R.string.host_ui_connect_selected_device) }

        val wiredBox = wired.boundsIn(waiting.view)
        val wirelessBox = wireless.boundsIn(waiting.view)
        assertEquals("both paths share one row", wiredBox.top, wirelessBox.top)
        assertEquals("both paths share one height", wiredBox.bottom, wirelessBox.bottom)
        assertTrue(
            "both paths are equal width",
            kotlin.math.abs(wiredBox.width() - wirelessBox.width()) <= 1,
        )
        assertTrue(
            "the connect action must be visible without scrolling: " +
                action.boundsIn(waiting.view),
            action.boundsIn(waiting.view).bottom <= 360,
        )
        waiting.close()
    }

    @Test
    fun compactLandscapeKeepsTheNetworkReleaseRecoveryInstructionVisible() {
        val waiting = home(640, 360)
        val initial = state()
        waiting.render(initial.copy(connection = initial.connection.copy(
            phase = HostConnectionPhase.CONNECTING,
            status = "Network release failed",
            connectEnabled = false,
            problem = ProjectionProblem(
                ProtocolId("carplay"),
                ProjectionProblemCategory.NETWORK,
                "network.release-failed",
                RequiredUserAction.RESTART_APP,
                retryable = false,
            ),
        )))
        waiting.view.layoutAt(640, 360)

        val instruction = context.getString(R.string.host_ui_action_restart_app)
        assertTrue(waiting.view.descendants().filterIsInstance<TextView>().any {
            it.text == instruction && it.visibility == View.VISIBLE && it.height > 0
        })
        waiting.close()
    }

    @Test
    fun anUltraWideWindowKeepsItsCenteredWorkspaceWithSystemBarsVisible() {
        val waiting = home(1_920, 720)
        waiting.render(state())
        for ((width, height) in listOf(1_920 to 720, 1_920 to 647, 1_800 to 647)) {
            waiting.view.layoutAt(width, height)
            val wired = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).boundsIn(waiting.view)
            val wireless = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG).boundsIn(waiting.view)
            assertTrue("wireless path stays on the left at ${height}dp", wireless.right < wired.left)
            assertTrue("the workspace stays centered", kotlin.math.abs(wireless.left + wired.right - width) <= 2)
            assertEquals(wireless.top, wired.top)
            assertEquals(wireless.bottom, wired.bottom)
            assertTrue(kotlin.math.abs(wireless.width() - wired.width()) <= 1)
            assertTrue("the two paths use the available width", wired.right - wireless.left >= width * .90f)
            assertTrue("the workspace reaches the bottom margin", wired.bottom >= height - 32)
            assertTrue(wired.bottom <= height && wireless.bottom <= height)
            val wiredCard = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
            assertEquals(1, wiredCard.descendants().filterIsInstance<ImageView>().count())
            val wirelessCard = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
            val picker = wirelessCard.descendants().filterIsInstance<android.widget.Spinner>().single()
            val connect = wirelessCard.descendants().filterIsInstance<Button>().single {
                it.visibility == View.VISIBLE &&
                    it.text == context.getString(R.string.host_ui_connect_selected_device)
            }
            assertTrue(connect.boundsIn(waiting.view).top - picker.boundsIn(waiting.view).bottom in 0..40)
        }
        waiting.close()
    }

    @Test
    fun theIdleConnectActionIsCentredInItsPath() {
        listOf(360 to 640, 800 to 480).forEach { (w, h) ->
            val waiting = home(w, h)
            waiting.render(state())
            waiting.view.layoutAt(w, h)
            val card = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
            val action = waiting.view.descendants()
                .filterIsInstance<Button>()
                .single { it.text == context.getString(R.string.host_ui_connect_selected_device) }

            val cardBox = card.boundsIn(waiting.view)
            val actionBox = action.boundsIn(waiting.view)
            assertTrue(
                "$w x $h: the action must be narrower than the path",
                actionBox.width() < cardBox.width() - 20,
            )
            val leftGap = actionBox.left - cardBox.left
            val rightGap = cardBox.right - actionBox.right
            assertTrue(
                "$w x $h: the action must be centred (gaps $leftGap / $rightGap)",
                kotlin.math.abs(leftGap - rightGap) <= 2,
            )
            waiting.close()
        }
    }

    private fun home(
        width: Int,
        height: Int,
        onConnectionCommand: (HostConnectionCommand) -> Unit = {},
    ): GeekPlayWaitingUi {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = DisplayMetrics.DENSITY_DEFAULT
        configuration.screenWidthDp = width
        configuration.screenHeightDp = height
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayWaitingUi(sized, onOpenSettings = {}, onConnectionCommand = onConnectionCommand)
    }

    private fun state(): HostUiState {
        val carPlay = ProtocolId("carplay")
        val usb = ConnectionMethodKey(carPlay, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(carPlay, ConnectionMethodId("wireless"))
        return HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(
                selectedMethodByProtocol = mapOf(carPlay to ConnectionMethodId("wireless")),
            ),
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = carPlay,
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                        protocolDisplayName = "CarPlay",
                        connectionDisplayName = "Wired CarPlay",
                    ),
                    testHostConnectionCapability(
                        protocol = carPlay,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = wireless,
                        initiation = ConnectionInitiation.SELECT_DEVICE,
                        protocolDisplayName = "CarPlay",
                        connectionDisplayName = "Wireless CarPlay",
                    ),
                    testHostConnectionCapability(
                        protocol = ProtocolId("carlife"),
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        protocolDisplayName = "CarLife",
                    ),
                ),
                discovery = HostConnectionDiscoveryUiState(
                    candidates = listOf(
                        HostWirelessProjectionCandidate(
                            id = "phone",
                            name = "Driver phone",
                            detail = "Paired",
                            methodKey = wireless,
                        ),
                    ),
                ),
                status = "Ready",
            ),
        )
    }

    private fun View.layoutAt(width: Int, height: Int) {
        fun once() {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, width, height)
        }
        once()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        once()
    }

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

    private fun View.boundsIn(ancestor: View): android.graphics.Rect =
        android.graphics.Rect().also { bounds ->
            getDrawingRect(bounds)
            (ancestor as ViewGroup).offsetDescendantRectToMyCoords(this, bounds)
        }
}
