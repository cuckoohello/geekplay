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
import com.geekplay.ui.geekplay.geekPlayHostPalette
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
    fun oneEnabledProtocolHidesTheSelectorAndReenablingRestoresIt() {
        for ((width, height) in listOf(320 to 640, 640 to 360, 1920 to 720)) {
            for (disabled in listOf(ProtocolId("carplay"), ProtocolId("carlife"))) {
                val waiting = home(width, height)
                val initial = state()
                val selected = if (disabled.value == "carplay") ProtocolId("carlife") else ProtocolId("carplay")
                val projection = testProjectionSettings(
                    selectedProtocol = disabled,
                    selectedMethodByProtocol = mapOf(
                        ProtocolId("carplay") to ConnectionMethodId("wireless"),
                        ProtocolId("carlife") to ConnectionMethodId("usb"),
                    ),
                )
                waiting.render(initial.copy(projection = projection))
                waiting.view.layoutAt(width, height)
                val settingsButton = waiting.view.descendants().filterIsInstance<ImageButton>().single {
                    it.contentDescription == context.getString(R.string.host_ui_open_connection_settings)
                }
                val settingsBounds = settingsButton.boundsIn(waiting.view)
                val single = initial.copy(projection = projection.withProtocolEnabled(disabled, false))
                waiting.render(single)
                waiting.view.layoutAt(width, height)
                assertEquals(selected, single.projection.selectedProtocol)
                val caption = if (selected.value == "carlife") "CarLife" else "CarPlay"
                assertTrue(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).descendants()
                    .filterIsInstance<TextView>().any { it.effectivelyVisible() && it.text == caption })
                val chip = waiting.view.findTagged(selected.value)
                assertTrue("single protocol chip must be hidden", !chip.effectivelyVisible())
                assertTrue(!waiting.view.findTagged(HOST_PROTOCOL_DROPDOWN_TAG).effectivelyVisible())
                assertTrue(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
                assertTrue(waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG).effectivelyVisible())
                assertEquals("hiding protocol choices must not move settings", settingsBounds, settingsButton.boundsIn(waiting.view))

                waiting.render(single.copy(projection = projection))
                waiting.view.layoutAt(width, height)
                assertTrue(waiting.view.findTagged(selected.value).effectivelyVisible() ||
                    waiting.view.findTagged(HOST_PROTOCOL_DROPDOWN_TAG).effectivelyVisible())
                waiting.close()
            }
        }
    }

    @Test
    fun bothProtocolsOffShowAnExplanationAndKeepSettingsAccessible() {
        for ((width, height) in listOf(320 to 640, 640 to 360, 1920 to 720)) {
            var settingsOpened = false
            val waiting = home(width, height, onOpenSettings = { settingsOpened = true })
            val initial = state().copy(projection = testProjectionSettings(
                selectedMethodByProtocol = mapOf(
                    ProtocolId("carplay") to ConnectionMethodId("wireless"),
                    ProtocolId("carlife") to ConnectionMethodId("usb"),
                ),
            ))
            try {
                waiting.render(initial)
                waiting.render(initial.copy(connection = initial.connection.copy(
                    phase = HostConnectionPhase.CONNECTED,
                    activeMethod = ConnectionMethodKey(ProtocolId("carplay"), ConnectionMethodId("wireless")),
                )))
                val allOff = initial.copy(projection = initial.projection
                    .withProtocolEnabled(ProtocolId("carplay"), false)
                    .withProtocolEnabled(ProtocolId("carlife"), false))
                waiting.render(allOff)
                waiting.view.layoutAt(width, height)
                assertTrue(!waiting.view.findTagged(HOST_PROTOCOL_SELECTOR_TAG).effectivelyVisible())
                assertTrue(!waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
                assertTrue(!waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG).effectivelyVisible())
                assertTrue(waiting.view.descendants().filterIsInstance<TextView>().any {
                    it.effectivelyVisible() && it.text == context.getString(R.string.host_ui_projection_disabled)
                })
                assertTrue(waiting.view.descendants().filterIsInstance<Button>().none { it.effectivelyVisible() })
                assertTrue(waiting.view.descendants().filterIsInstance<TextView>().none {
                    it.effectivelyVisible() && it.contentDescription?.contains("CarPlay") == true
                })
                val settings = waiting.view.descendants().filterIsInstance<ImageButton>().single {
                    it.contentDescription == context.getString(R.string.host_ui_open_connection_settings)
                }
                assertTrue(settings.effectivelyVisible())
                settings.performClick()
                assertTrue(settingsOpened)

                waiting.render(allOff.copy(projection = allOff.projection.withProtocolEnabled(ProtocolId("carlife"), true)))
                waiting.view.layoutAt(width, height)
                assertTrue(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).effectivelyVisible())
                assertTrue(waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).descendants()
                    .filterIsInstance<TextView>().any { it.effectivelyVisible() && it.text == "CarLife" })
            } finally { waiting.close() }
        }
    }

    @Test
    fun temporarilyUnavailableProtocolsRemainInTheSelectorWhenEnabled() {
        val waiting = home(640, 360)
        val initial = state()
        waiting.render(initial.copy(connection = initial.connection.copy(
            capabilities = initial.connection.capabilities.map { it.copy(available = false) },
        )))
        waiting.view.layoutAt(640, 360)
        assertTrue(waiting.view.findTagged("carplay").effectivelyVisible())
        assertTrue(waiting.view.findTagged("carlife").effectivelyVisible())
        waiting.close()
    }

    @Test
    fun protocolChoicesStayInTheToolbarWithoutOverlappingBrandAndSettings() {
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
            if (w >= 520) {
                assertTrue(protocolRow.top < brandRow.bottom && brandRow.top < protocolRow.bottom)
                assertTrue(brandRow.right <= protocolRow.left && protocolRow.right <= settingsRow.left)
            } else {
                assertTrue("narrow windows give protocol choices their own toolbar row", protocolRow.top >= brandRow.bottom)
            }
            assertTrue(settingsRow.top < brandRow.bottom && brandRow.top < settingsRow.bottom)
            assertTrue(
                "$w x $h: the paths must start below the toolbar",
                wired.boundsIn(waiting.view).top >= maxOf(brandRow.bottom, protocolRow.bottom),
            )
            assertTrue("brand and settings must not overlap", brandRow.right <= settingsRow.left)
            waiting.close()
        }
    }

    @Test
    fun narrowToolbarKeepsBothProtocolChoicesFullyVisibleAndSelectable() {
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting = home(320, 640, commands::add)
        waiting.render(state())
        waiting.view.layoutAt(320, 640)
        for (protocol in listOf("carplay", "carlife")) {
            val button = waiting.view.findTagged(protocol) as Button
            assertTrue(button.effectivelyVisible())
            assertTrue(android.graphics.Rect(0, 0, 320, 640).contains(button.boundsIn(waiting.view)))
            assertEquals(0, button.layout.getEllipsisCount(0))
        }
        waiting.view.findTagged("carlife").performClick()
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
            .single { it.text == context.getString(R.string.host_ui_connect_now) }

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
            assertTrue("the workspace leaves the agreed action gutter", height - wired.bottom in 28..72)
            assertTrue(wired.bottom <= height && wireless.bottom <= height)
            val wiredCard = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
            assertEquals(1, wiredCard.descendants().filterIsInstance<ImageView>().count())
            val wirelessCard = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
            assertTrue(wirelessCard.descendants().filterIsInstance<TextView>().any { it.text == "Driver phone" })
            assertTrue("one phone does not need a picker", wirelessCard.descendants().none { it is android.widget.Spinner })
            val connect = wirelessCard.descendants().filterIsInstance<Button>().single {
                it.visibility == View.VISIBLE &&
                    it.text == context.getString(R.string.host_ui_connect_now)
            }
            assertTrue(connect.boundsIn(waiting.view).bottom <= wireless.bottom)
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
                .single { it.text == context.getString(R.string.host_ui_connect_now) }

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

    @Test
    fun portraitConnectActionKeepsAGapFromThePathDivider() {
        val waiting = home(360, 640)
        waiting.render(state())
        waiting.view.layoutAt(360, 640)

        val card = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        val action = waiting.view.descendants()
            .filterIsInstance<Button>()
            .single { it.text == context.getString(R.string.host_ui_connect_now) }
        val gap = card.boundsIn(waiting.view).bottom - action.boundsIn(waiting.view).bottom

        assertTrue("connect action must not touch the path divider: $gap px", gap >= context.dp(12))
        waiting.close()
    }

    @Test
    fun idleHomeKeepsProtocolsAndSettingsInlineWithoutDiagnostics() {
        val waiting = HostConnectionHomeUi(context, "GeekPlay", geekPlayHostPalette(dark = true),
            onOpenSettings = {}, onRetryConnection = {}, onConnectionCommand = {}, onOpenHeadUnitCheck = {})
        waiting.render(state())
        waiting.view.layoutAt(1920, 720)
        val protocol = waiting.view.findTagged(HOST_PROTOCOL_SELECTOR_TAG).boundsIn(waiting.view)
        val settings = waiting.view.descendants().filterIsInstance<ImageButton>()
            .single { it.contentDescription == context.getString(R.string.host_ui_open_connection_settings) }
        val gear = settings.boundsIn(waiting.view)
        assertTrue(waiting.view.findTagged("carplay").effectivelyVisible())
        assertTrue(waiting.view.findTagged("carlife").effectivelyVisible())
        assertTrue(settings.effectivelyVisible())
        assertTrue(protocol.top < gear.bottom && gear.top < protocol.bottom)
        assertTrue(protocol.right <= gear.left)
        val diagnostics = listOf(R.string.host_check_title, R.string.host_check_action, R.string.host_check_view_diagnostics)
            .map(context::getString)
        assertTrue("idle home must not offer diagnostics", waiting.view.descendants().none {
            it.effectivelyVisible() && (it.contentDescription in diagnostics || (it as? TextView)?.text in diagnostics)
        })
        waiting.close()
    }

    private fun home(
        width: Int,
        height: Int,
        onConnectionCommand: (HostConnectionCommand) -> Unit = {},
        onOpenSettings: () -> Unit = {},
    ): GeekPlayWaitingUi {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = DisplayMetrics.DENSITY_DEFAULT
        configuration.screenWidthDp = width
        configuration.screenHeightDp = height
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayWaitingUi(sized, onOpenSettings = onOpenSettings, onConnectionCommand = onConnectionCommand)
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
                    testHostConnectionCapability(
                        protocol = ProtocolId("carlife"),
                        kind = ConnectionMethodKind.WIRELESS,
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

    private fun View.effectivelyVisible(): Boolean =
        visibility == View.VISIBLE && ((parent as? View)?.effectivelyVisible() ?: true)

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
