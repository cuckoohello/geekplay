package com.geekplay.ui.host

import android.content.Context
import com.geekplay.ui.geekplay.GeekPlayHostUi
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Three-pane settings behaviour on a head-unit sized window.
 *
 * The group list and the detail pane must coexist: selecting a group replaces only the detail
 * content, so the overview and its scroll position survive the interaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class HostSettingsThreePaneTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun groupListAndDetailPaneCoexistOnAHeadUnitWindow() {
        val view = create()
        view.view.layoutAt(1_920, 720)

        val groupList = view.view.findViewById<View>(R.id.host_settings_group_list)
        val detailPane = view.view.findViewById<View>(R.id.host_settings_detail_pane)
        assertNotNull("group list", groupList)
        assertNotNull("detail pane", detailPane)
        val connection = requireNotNull(view.view.findViewWithTag<ViewGroup>("CONNECTION"))
        val label = connection.getChildAt(1) as TextView
        assertEquals(0, label.layout.getEllipsisCount(0))
        assertEquals(
            "two-column content must not coexist with the group list",
            null,
            view.view.findViewById<View?>(R.id.host_settings_content_columns),
        )

        val rows = view.view.descendants()
            .filter { it.id == R.id.host_settings_group_row }
            .toList()
        assertTrue(
            "expected the protocol group and the shared wireless group, got ${rows.size}",
            rows.size >= 2,
        )
        assertTrue(
            "every group row needs a note",
            rows.all { row ->
                row.descendants().filterIsInstance<TextView>().count() >= 2
            },
        )
        view.close()
    }

    @Test
    fun selectingAGroupReplacesOnlyTheDetailPane() {
        val view = create()
        view.view.layoutAt(1_920, 720)

        val listBefore = view.view.findViewById<View>(R.id.host_settings_group_list)
        val rows = view.view.descendants()
            .filter { it.id == R.id.host_settings_group_row }
            .toList()
        val firstSelected = rows.first { it.isSelected }
        val target = rows.last()
        assertFalse("need two distinct groups", firstSelected === target)

        val detailBefore = view.view.findViewById<View>(R.id.host_settings_detail_pane)
        val textBefore = detailBefore.descendants().filterIsInstance<TextView>()
            .joinToString("\n") { it.text.toString() }

        target.performClick()
        view.view.layoutAt(1_920, 720)

        assertTrue(
            "group list instance must be preserved",
            listBefore === view.view.findViewById<View>(R.id.host_settings_group_list),
        )
        assertTrue(
            "detail pane instance must be preserved",
            detailBefore === view.view.findViewById<View>(R.id.host_settings_detail_pane),
        )
        val textAfter = detailBefore.descendants().filterIsInstance<TextView>()
            .joinToString("\n") { it.text.toString() }
        assertTrue("detail content must change", textAfter != textBefore)
        assertTrue("clicked group becomes selected", target.isSelected)
        assertFalse("previous group is no longer selected", firstSelected.isSelected)
        view.close()
    }

    @Test
    fun eachProtocolGroupShowsOnlyItsOwnConnectionControls() {
        val view = create()
        view.view.layoutAt(1_920, 720)
        val detail = view.view.findViewById<View>(R.id.host_settings_detail_pane)
        val carPlayToggle = context.getString(R.string.host_settings_protocol_enabled, "CarPlay")
        val carLifeToggle = context.getString(R.string.host_settings_protocol_enabled, "CarLife")

        assertTrue(carPlayToggle in detail.texts())
        assertFalse(carLifeToggle in detail.texts())
        requireNotNull(view.view.findViewWithTag<View>("protocol-carlife")).performClick()
        assertTrue(carLifeToggle in detail.texts())
        assertFalse(carPlayToggle in detail.texts())
        view.close()
    }

    @Test
    fun switchingCategoryKeepsTheNavigationRailAndDetailPaneMounted() {
        val view = create()
        view.view.layoutAt(1_920, 720)
        val rail = view.view.findViewById<View>(R.id.host_settings_navigation_rail)
        val detail = view.view.findViewById<View>(R.id.host_settings_detail_pane)
        val display = requireNotNull(rail.findViewWithTag<View>("DISPLAY"))
        val bounds = listOf(display.left, display.top, display.right, display.bottom)

        display.performClick()
        view.view.layoutAt(1_920, 720)

        assertSame(rail, view.view.findViewById<View>(R.id.host_settings_navigation_rail))
        assertSame(detail, view.view.findViewById<View>(R.id.host_settings_detail_pane))
        assertEquals(bounds, listOf(display.left, display.top, display.right, display.bottom))
        assertTrue(display.isSelected)
        assertNotNull(view.view.findViewWithTag<View>("appearance"))
        assertFalse(context.getString(R.string.host_settings_protocol_enabled, "CarPlay") in detail.texts())
        view.close()
    }

    @Test
    fun navigationDestinationKeepsTheSelectedGroup() {
        val view = create()
        view.view.layoutAt(1_920, 720)
        val rows = view.view.descendants()
            .filter { it.id == R.id.host_settings_group_row }
            .toList()
        val target = rows.last()
        val targetTag = target.tag as String

        target.performClick()
        val destination = requireNotNull(view.navigationDestination())
        assertTrue(
            "destination must carry the selected group: $destination",
            destination.endsWith(targetTag),
        )

        val restored = create()
        restored.restoreNavigationDestination(destination)
        restored.view.layoutAt(1_920, 720)
        val restoredRow = restored.view.descendants()
            .first { it.id == R.id.host_settings_group_row && it.tag == targetTag }
        assertTrue("restored group is selected", restoredRow.isSelected)
        view.close()
        restored.close()
    }

    @Test
    fun categoryRailKeepsEveryCategoryReachableWhenFiveRowsDoNotFit() {
        val settings = create(width = 800, height = 400)
        for (height in listOf(400, 330, 400)) {
            repeat(2) { settings.view.layoutAt(800, height) }
            val rows = settings.view.findViewById<LinearLayout>(R.id.host_settings_navigation)
            val viewport = rows.parent as android.widget.ScrollView
            assertEquals(5, rows.childCount)
            val last = rows.getChildAt(rows.childCount - 1)
            if (last.bottom > viewport.height) {
                viewport.scrollTo(0, rows.measuredHeight)
                settings.view.layoutAt(800, height)
                assertTrue(
                    "The last category must be reachable by scrolling: viewport=${viewport.height}, " +
                        "last=${last.top}..${last.bottom}, rows=${(0 until rows.childCount).map { rows.getChildAt(it).height }}",
                    last.bottom - viewport.scrollY <= viewport.height + 1,
                )
            }
            for (index in 0 until rows.childCount) {
                val row = rows.getChildAt(index)
                assertTrue(row.height >= settings.view.context.dp(48))
                assertTrue(kotlin.math.abs(row.height - last.height) <= 1)
            }
            assertEquals(settings.view.context.dp(if (viewport.height < settings.view.context.dp(56 * 5)) 2 else 6), last.paddingTop)
        }
        settings.close()
    }

    @Test
    fun narrowWindowsKeepTheSinglePaneLayout() {
        val view = create(width = 800, height = 480)
        view.view.layoutAt(800, 480)

        assertEquals(
            "narrow window must not use the three-pane layout",
            null,
            view.view.findViewById<View?>(R.id.host_settings_group_list),
        )
        assertNotNull(
            "narrow window keeps its workspace",
            view.view.findViewById<View>(R.id.host_settings_workspace),
        )
        view.close()
    }

    @Test
    fun narrowLabelledRailsKeepTheReturnActionInsideTheRail() {
        for (width in listOf(600, 800, 1_024)) {
            val settings = create(width = width, height = 480)
            settings.view.layoutAt(width, 480)
            val rail = settings.view.findViewById<ViewGroup>(R.id.host_settings_navigation_rail)
            val close = rail.findViewById<View>(R.id.host_settings_back)
            val bounds = android.graphics.Rect()
            close.getDrawingRect(bounds)
            rail.offsetDescendantRectToMyCoords(close, bounds)
            assertTrue("close action outside ${rail.width}px rail: $bounds", bounds.left >= 0 && bounds.right <= rail.width)
            assertTrue(close.width >= 44 && close.height >= 44)
            assertTrue(close.isClickable && close.isFocusable)
            settings.close()
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theReturnHeaderOnlyShowsItsTitleWhenTheWholeTitleFits() {
        for ((width, height, showTitle) in listOf(Triple(576, 996, false), Triple(1024, 548, false), Triple(1920, 720, true))) {
            val settings = create(width = width, height = height)
            settings.view.layoutAt(width, height)
            val back = settings.view.findViewById<ViewGroup>(R.id.host_settings_back)
            val label = back.descendants().filterIsInstance<TextView>().singleOrNull { it.visibility == View.VISIBLE }
            assertEquals("$width x $height: only a complete title belongs in the rail", showTitle, label != null)
            assertEquals(context.getString(R.string.host_settings_return_previous), back.contentDescription)
            assertTrue(back.width >= 44 && back.height >= 44 && back.isClickable)
            if (label != null) {
                assertEquals(1, label.lineCount)
                assertEquals(0, label.layout.getEllipsisCount(0))
            }
            settings.close()
        }
    }

    @Test
    fun narrowSettingsKeepSteeringWheelControls() {
        val geekPlay = create(width = 320, height = 640)
        requireNotNull(geekPlay.view.findViewWithTag<View>("DRIVING")).performClick()
        val learn = context.getString(R.string.host_settings_steering_wheel_learn)
        for (settings in listOf(geekPlay)) {
            settings.view.layoutAt(320, 640)
            assertTrue(learn in settings.view.texts())
            settings.close()
        }
    }

    @Test
    fun pairedActionsStackInANarrowWorkspaceWithoutLosingEitherButton() {
        val controls = HostSettingsControls(context, geekPlayHostPalette(dark = false))
        val clicks = mutableListOf<String>()
        val first = controls.action("First") { clicks += "first" }
        val second = controls.action("Second") { clicks += "second" }
        val row = controls.actionRow(listOf(first, second))
        row.layoutAt(context.dp(220), context.dp(160))

        for (button in listOf(first, second)) {
            assertTrue(button.left >= 0 && button.right <= row.width)
            assertTrue(button.height >= context.dp(44))
            button.performClick()
        }
        assertTrue(second.top >= first.bottom)
        assertEquals(listOf("first", "second"), clicks)

        row.layoutAt(context.dp(640), context.dp(160))
        assertEquals(first.top, second.top)
        assertTrue(second.left >= first.right)
    }

    @Test
    fun threePaneGroupsRenderTheirOwnProtocolControlsAndHideUnsupportedEntries() {
        val view = create(contribution = object : HostProtocolSettingsContribution {
            override val protocolId = ProtocolId("carplay")

            override fun build(
                section: HostProtocolSettingsSection,
                environment: HostProtocolSettingsEnvironment,
            ): HostProtocolSettingsScreenModel {
                val label = when (section) {
                    HostProtocolSettingsSection.DISPLAY -> "Protocol display preview"
                    HostProtocolSettingsSection.AUDIO -> "Protocol microphone control"
                    HostProtocolSettingsSection.AUDIO_OUTPUT -> "Protocol audio output"
                    else -> return HostProtocolSettingsScreenModel.EMPTY
                }
                return HostProtocolSettingsScreenModel(listOf(HostProtocolSettingsGroupModel(
                    title = label,
                    items = listOf(HostProtocolSettingsItemModel.Text(value = "$label details")),
                )))
            }
        })
        val detail = view.view.findViewById<View>(R.id.host_settings_detail_pane)
        requireNotNull(view.view.findViewWithTag<View>("DISPLAY")).performClick()
        requireNotNull(view.view.findViewWithTag<View>("display-carplay")).performClick()
        assertTrue("Protocol display preview details" in detail.texts())
        assertEquals(null, view.view.findViewWithTag<View>("safe-area"))

        requireNotNull(view.view.findViewWithTag<View>("CONNECTION")).performClick()
        requireNotNull(view.view.findViewWithTag<View>("protocol-carplay")).performClick()
        assertFalse("Protocol audio output details" in detail.texts())
        requireNotNull(view.view.findViewWithTag<View>("SOUND")).performClick()
        requireNotNull(view.view.findViewWithTag<View>("sound-carplay")).performClick()
        assertTrue("Protocol audio output details" in detail.texts())
        requireNotNull(view.view.findViewWithTag<View>("microphone")).performClick()
        assertTrue("Protocol microphone control details" in detail.texts())
        assertFalse("Protocol audio output details" in detail.texts())
        view.close()
    }

    private fun create(
        width: Int = 1_920,
        height: Int = 720,
        contribution: HostProtocolSettingsContribution? = null,
    ): HostSettingsView {
        val configuration = Configuration(context.resources.configuration)
        configuration.densityDpi = DisplayMetrics.DENSITY_DEFAULT
        configuration.screenWidthDp = width
        configuration.screenHeightDp = height
        val sized = context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = width
            it.resources.displayMetrics.heightPixels = height
        }
        return GeekPlayHostUi.createSettingsView(

            context = sized,

            initialState = HostSettingsUiState(
                productIdentity = ProductIdentity("Test Product", "test-product"),
                draft = testProductSettings(host = testHostSettings()),
                protocolSettingsContributions = HostProtocolSettingsContributionCatalog(
                    listOfNotNull(contribution),
                ),
                availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
                hotspotSummary = "Stopped",
                manualHotspotError = null,
                appVersionName = "test",
                canExitApplication = true,
                connection = HostConnectionUiState(
                    capabilities = listOf(
                        testHostConnectionCapability(
                            protocol = ProtocolId("carplay"),
                            kind = ConnectionMethodKind.WIRELESS,
                            available = true,
                            protocolDisplayName = "CarPlay",
                        ),
                        testHostConnectionCapability(
                            protocol = ProtocolId("carlife"),
                            kind = ConnectionMethodKind.USB,
                            available = true,
                            protocolDisplayName = "CarLife",
                        ),
                    ),
                ),
            ),
            commands = HostCommandCallbacks({}, {}, {}, {}, {}),
        )
    }

    private fun View.texts(): List<String> =
        descendants().filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun View.layoutAt(width: Int, height: Int) {
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, width, height)
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (index in 0 until childCount) {
                yieldAll(getChildAt(index).descendants())
            }
        }
    }
}
