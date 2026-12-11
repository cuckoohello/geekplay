package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Spinner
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        listOf(360 to 640, 640 to 360, 800 to 480, 1920 to 720).forEach { (w, h) ->
            val waiting = home(w, h)
            waiting.render(state())
            waiting.view.layoutAt(w, h)

            val brandText = waiting.view.descendants()
                .filterIsInstance<TextView>()
                .single { it.text == "GeekPlay" }
            val brand = if (brandText.effectivelyVisible()) brandText else waiting.view.descendants().single {
                it.contentDescription == context.getString(R.string.host_ui_product_logo, "GeekPlay")
            }
            val chip = waiting.view.findTagged(ProtocolId("carplay").value)
            val protocol = if (chip.effectivelyVisible()) chip else waiting.view.findTagged(HOST_PROTOCOL_DROPDOWN_TAG)
            if (chip.effectivelyVisible()) {
                val alternate = waiting.view.findTagged(ProtocolId("carlife").value) as Button
                assertEquals(1, alternate.lineCount)
                assertEquals(0, alternate.layout.getEllipsisCount(0))
            }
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
            assertTrue(settings.effectivelyVisible())
            assertEquals(context.dp(48), settingsRow.width())
            assertEquals(context.dp(48), settingsRow.height())
            assertTrue("home settings should be icon-only", waiting.view.descendants().filterIsInstance<TextView>().none {
                it.effectivelyVisible() && it.text == context.getString(R.string.host_settings_title)
            })
            assertTrue(protocol.effectivelyVisible())
            assertTrue(protocolRow.top < brandRow.bottom && brandRow.top < protocolRow.bottom)
            assertTrue(brandRow.right <= protocolRow.left && protocolRow.right <= settingsRow.left)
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeProtocolLabelsUseAnInlineDropdownWithBothSelectableProtocols() {
        val commands = mutableListOf<HostConnectionCommand>()
        val waiting = home(320, 640, commands::add, fontScale = 2f)
        val initial = state()
        val labels = mapOf(ProtocolId("carplay") to "Wireless CarPlay projection", ProtocolId("carlife") to "Wireless CarLife projection")
        val rendered = initial.copy(connection = initial.connection.copy(capabilities = initial.connection.capabilities.map {
            it.copy(protocolDisplayName = labels.getValue(it.protocol))
        }))
        waiting.render(rendered)
        waiting.view.layoutAt(320, 640)
        val dropdown = waiting.view.findTagged(HOST_PROTOCOL_DROPDOWN_TAG) as Spinner
        val adapter = dropdown.adapter
        assertTrue(dropdown.effectivelyVisible())
        assertEquals(labels.values.toList(), (0 until adapter.count).map { adapter.getItem(it) })
        assertTrue(android.graphics.Rect(0, 0, 320, 640).contains(dropdown.boundsIn(waiting.view)))
        dropdown.setSelection(1)
        // A connection status refresh can run before Spinner dispatches the selection.
        waiting.render(rendered.copy(connection = rendered.connection.copy(detail = "Updated")))
        waiting.view.layoutAt(320, 640)
        assertSame(adapter, dropdown.adapter)
        assertEquals(listOf(HostConnectionCommand.SelectProtocol(ProtocolId("carlife"))), commands)
        waiting.close()
    }

    @Test
    fun theIdleHonorToolbarKeepsProtocolsAndSettingsInlineWithoutDiagnostics() {
        val actual = Configuration(context.resources.configuration).apply {
            densityDpi = DisplayMetrics.DENSITY_XXHIGH
            screenWidthDp = 598
            screenHeightDp = 360
        }
        val sized = context.createConfigurationContext(actual)
        val waiting = HostConnectionHomeUi(sized, "GeekPlay", geekPlayHostPalette(dark = true),
            onOpenSettings = {}, onRetryConnection = {}, onConnectionCommand = {}, onOpenHeadUnitCheck = {})
        waiting.render(state())
        waiting.view.layoutAt(1793, 1080)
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

    @Test
    fun aRunningControllerRepairHidesTheRepairAndDiagnosticsButtons() {
        val waiting = home(1920, 720)
        val base = state()
        waiting.render(
            base.copy(
                connection = base.connection.copy(
                    phase = HostConnectionPhase.FAILED,
                    problem = ProjectionProblem(
                        protocolId = ProtocolId("carplay"),
                        category = ProjectionProblemCategory.PLATFORM,
                        diagnosticCode = "protocol.iap2-ready",
                        requiredAction = RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
                        retryable = true,
                    ),
                    retryAvailable = true,
                    repair = HostRepairProgressUiState(
                        stageCode = "waiting-phone",
                        stageLabel = "Waiting for phone",
                        stepIndex = 0,
                        state = HostRepairStageState.RUNNING,
                    ),
                ),
            ),
        )
        waiting.view.layoutAt(1920, 720)
        val visibleLabels = waiting.view.descendants()
            .filter { it.effectivelyVisible() }
            .mapNotNull { (it as? TextView)?.text?.toString() }

        assertTrue(
            "repair action must disappear while the ladder is running",
            context.getString(R.string.host_ui_repair_controller) !in visibleLabels,
        )
        assertTrue(
            "diagnostics must only appear after the repair fails",
            context.getString(R.string.host_check_view_diagnostics) !in visibleLabels,
        )
        waiting.close()
    }

    @Test
    fun aPhoneLandscapePutsBothPathsSideBySideAndKeepsTheActionOnScreen() {
        for ((width, height, density) in listOf(Triple(640, 360, 160), Triple(1793, 1080, 480))) {
            val waiting = home(width, height, densityDpi = density)
            waiting.render(state())
            waiting.view.layoutAt(width, height)

            val wiredBox = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG).boundsIn(waiting.view)
            val wirelessBox = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG).boundsIn(waiting.view)
            val actionBox = waiting.view.descendants().filterIsInstance<Button>()
                .single { it.text == context.getString(R.string.host_ui_connect_now) }.boundsIn(waiting.view)

            assertEquals("both paths share one row at $width x $height / $density dpi", wiredBox.top, wirelessBox.top)
            assertEquals("both paths share one height", wiredBox.bottom, wirelessBox.bottom)
            assertTrue("both paths are equal width", kotlin.math.abs(wiredBox.width() - wirelessBox.width()) <= 1)
            assertTrue("the connect action stays inside its path: $actionBox", wirelessBox.contains(actionBox))
            waiting.close()
        }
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
        val waiting = home(1_920, 720, style = HostHomeStyle.VEHICLE)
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
            assertEquals("the workspace leaves the vehicle edge inset", 28, height - wired.bottom)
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
    @Config(qualifiers = "zh-rCN")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stackedWirelessPathKeepsTheReadyHintAboveTheDevicePicker() {
        val width = 1080
        val height = 1721
        val waiting = home(width, height, densityDpi = DisplayMetrics.DENSITY_XXHIGH)
        val initial = state()
        val phone = initial.connection.discovery.candidates.single()
        waiting.render(initial.copy(connection = initial.connection.copy(
            discovery = HostConnectionDiscoveryUiState(
                candidates = listOf(phone, phone.copy(id = "other", name = "Other phone")),
                selectedCandidateIds = mapOf(phone.methodKey to phone.id),
            ),
        )))
        waiting.view.layoutAt(width, height)

        val card = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
        val picker = card.findTagged(HOST_CANDIDATE_DROPDOWN_TAG) as Spinner
        assertEquals(2, picker.adapter.count)
        assertTrue(picker.selectedItem.toString().startsWith(phone.name))
        val hint = card.descendants().filterIsInstance<TextView>().single {
            it.text == context.getString(R.string.host_ui_ready_to_connect)
        }
        val viewport = hint.parent.parent as View
        val hintBounds = hint.boundsIn(waiting.view)
        assertTrue("ready hint is clipped by its viewport: $hintBounds", viewport.boundsIn(waiting.view).contains(hintBounds))
        assertTrue(hintBounds.bottom <= picker.boundsIn(waiting.view).top)
        assertTrue(card.descendants().filterIsInstance<TextView>().none { it.text == phone.name && it.effectivelyVisible() })
        waiting.close()
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun manualHotspotInstructionsAreFullyVisibleWithADevicePicker() {
        val waiting = home(1080, 1721, densityDpi = DisplayMetrics.DENSITY_XXHIGH)
        val initial = state()
        val phone = initial.connection.discovery.candidates.single()
        waiting.render(initial.copy(connection = initial.connection.copy(
            originalHotspot = mapOf(phone.methodKey to HostOriginalHotspot.MANUAL),
            discovery = HostConnectionDiscoveryUiState(
                candidates = listOf(phone, phone.copy(id = "other", name = "Other phone")),
                selectedCandidateIds = mapOf(phone.methodKey to phone.id),
            ),
        )))

        for ((width, height) in listOf(1080 to 1721, 1793 to 1008, 1080 to 1721)) {
            waiting.view.layoutAt(width, height)
            val card = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
            val picker = card.findTagged(HOST_CANDIDATE_DROPDOWN_TAG)
            val help = card.descendants().filterIsInstance<TextView>().single {
                it.text == it.context.getString(R.string.host_ui_hotspot_manual_help)
            }
            val helpBounds = help.boundsIn(waiting.view)
            val viewport = help.parent.parent as View
            val visibleBounds = viewport.boundsIn(waiting.view)
            assertTrue("hotspot help $helpBounds must fit inside $visibleBounds at $width x $height", visibleBounds.contains(helpBounds))
            assertTrue(helpBounds.bottom <= picker.boundsIn(waiting.view).top)
        }
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun actualViewportFitsBothPathsAndKeepsWrappedCopyAlignedAcrossDensities() {
        for ((width, height, density) in listOf(Triple(1792, 1008, 480), Triple(1920, 648, 160), Triple(1536, 840, 240))) {
            val style = if (density == 480) HostHomeStyle.HANDHELD else HostHomeStyle.VEHICLE
            val waiting = home(width, height, densityDpi = density, fontScale = 1.3f, style = style)
            val original = state()
            val candidate = original.connection.discovery.candidates.single().copy(name = "Driver's iPhone with a longer Bluetooth name")
            waiting.render(original.copy(connection = original.connection.copy(discovery = HostConnectionDiscoveryUiState(candidates = listOf(candidate)))))
            waiting.view.layoutAt(width, height)
            val wireless = waiting.view.findTagged(HOST_WIRELESS_PATH_CARD_TAG)
            val wired = waiting.view.findTagged(HOST_WIRED_PATH_CARD_TAG)
            assertTrue(wireless.boundsIn(waiting.view).right < wired.boundsIn(waiting.view).left)
            fun text(card: View, value: String) = card.descendants().filterIsInstance<TextView>().single { it.text == value && it.effectivelyVisible() }
            val wirelessTitle = text(wireless, candidate.name)
            val wiredTitle = text(wired, context.getString(R.string.host_ui_wired_ready))
            assertEquals(wirelessTitle.boundsIn(waiting.view).top, wiredTitle.boundsIn(waiting.view).top)
            for (card in listOf(wireless, wired)) {
                for (label in card.descendants().filterIsInstance<TextView>().filter { it.effectivelyVisible() }) {
                    val visible = android.graphics.Rect()
                    assertTrue("$width × $height: ${label.text} missing", label.getGlobalVisibleRect(visible))
                    assertEquals("$width × $height: ${label.text} clipped", label.boundsIn(waiting.view), visible)
                }
            }
            waiting.close()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sixRepairStagesUseTheirAvailableWidthAndCollapseToTheTrueStep() {
        val waiting = home(1920, 648, style = HostHomeStyle.VEHICLE, fontScale = 1.3f)
        val original = state()
        val repair = HostRepairProgressUiState("copying-target", "Writing replacement firmware", 3)
        val repairing = original.copy(connection = original.connection.copy(phase = HostConnectionPhase.FAILED,
            disconnectEnabled = true, status = "Repairing head-unit firmware", repair = repair))
        waiting.render(repairing)
        val first = context.getString(R.string.host_repair_step_verify)
        val current = context.getString(R.string.host_repair_step_write)
        fun visible() = waiting.view.descendants().filterIsInstance<TextView>().filter { it.effectivelyVisible() }.map { it.text.toString() }.toList()
        for (width in listOf(1920, 460, 1920)) {
            waiting.view.layoutAt(width, 648)
            val labels = visible()
            assertTrue(repair.stageLabel in labels)
            assertEquals(width == 1920, first in labels && current in labels)
            assertEquals(width == 460, "4/6 · $current" in labels)
        }
        waiting.render(repairing.copy(connection = repairing.connection.copy(repair = repair.copy(
            stageCode = "waiting-phone", stageLabel = "Waiting for phone to reconnect", stepIndex = -1))))
        waiting.view.layoutAt(460, 648)
        assertTrue("Waiting for phone to reconnect" in visible())
        assertTrue(visible().none { it.startsWith("1/6") })
        waiting.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun columnsFitEachHalfAtThePixelBoundaryAndUseHeightAsATiebreaker() {
        val sized = home(800, 480).use { it.view.context }
        fun card(minimum: Int) = HostConnectionCard(sized, TextView(sized).apply { text = "Connection" },
            listOf(TextView(sized).apply { text = "Ready"; minHeight = 220 }), Button(sized).apply { text = "Connect" },
            { minimum }, geekPlayHostPalette(false))
        val left = card(180)
        val right = card(280)
        val paths = HostConnectionPaths(sized, left, right, 12)
        paths.preferColumns = true
        paths.layoutAt(570, 580)
        assertTrue(left.bottom <= right.top)
        paths.layoutAt(571, 580)
        assertEquals(left.top, right.top)
        assertEquals(280, right.width)
        paths.preferColumns = false
        paths.layoutAt(572, 720)
        assertTrue(left.bottom <= right.top)
        paths.layoutAt(572, 400)
        assertEquals(left.top, right.top)
        assertTrue(right.bottom <= paths.height)
    }

    private fun home(
        width: Int,
        height: Int,
        onConnectionCommand: (HostConnectionCommand) -> Unit = {},
        onOpenSettings: () -> Unit = {},
        densityDpi: Int = DisplayMetrics.DENSITY_DEFAULT,
        fontScale: Float = 1f,
        style: HostHomeStyle = HostHomeStyle.HANDHELD,
    ): GeekPlayWaitingUi {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = densityDpi
        configuration.fontScale = fontScale
        configuration.screenWidthDp = width * DisplayMetrics.DENSITY_DEFAULT / densityDpi
        configuration.screenHeightDp = height * DisplayMetrics.DENSITY_DEFAULT / densityDpi
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayWaitingUi(sized, homeStyle = style, onOpenSettings = onOpenSettings, onConnectionCommand = onConnectionCommand)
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
