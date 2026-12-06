package com.geekplay.ui.host

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostLayoutSpecTest {
    @Test
    fun representativeWindowsUseAvailableSpaceRatherThanDeviceIdentity() {
        // GKUI head unit: 1920x720 at density 1 keeps the reference 160dp rail.
        val e01Landscape = spec(1_920, 720, 1f)
        assertEquals(HostOrientation.LANDSCAPE, e01Landscape.orientation)
        assertTrue(e01Landscape.usesVerticalNavigation)
        assertTrue(e01Landscape.usesThreePaneContent)
        assertEquals(160, e01Landscape.railWidthDp)
        assertFalse(e01Landscape.usesIconOnlyNavigation)

        // Compact head unit keeps the same rail + workspace structure at the labelled minimum.
        val compactHeadUnit = spec(800, 480, 1f)
        assertTrue(compactHeadUnit.usesVerticalNavigation)
        assertEquals(96, compactHeadUnit.railWidthDp)
        assertFalse(compactHeadUnit.usesIconOnlyNavigation)

        // 1920x1080 at 3x is a 640x360dp window: still wide enough for a labelled 96dp rail.
        val highDensityPhoneLandscape = spec(1_920, 1_080, 3f)
        assertTrue(highDensityPhoneLandscape.isShortLandscape)
        assertTrue(highDensityPhoneLandscape.usesVerticalNavigation)
        assertEquals(96, highDensityPhoneLandscape.railWidthDp)
        assertFalse(highDensityPhoneLandscape.usesIconOnlyNavigation)

        // 1860x2480 at 1.875x is a 992x1323dp tablet: proportional rail, labelled.
        val wideTabletPortrait = spec(1_860, 2_480, 1.875f)
        assertEquals(HostOrientation.PORTRAIT, wideTabletPortrait.orientation)
        assertTrue(wideTabletPortrait.usesVerticalNavigation)
        assertEquals(96, wideTabletPortrait.railWidthDp)
        assertFalse(wideTabletPortrait.usesIconOnlyNavigation)

        // A phone keeps the rail too: the settings screen is one structure at every size.
        val phonePortrait = spec(1_080, 1_920, 3f)
        assertEquals(HostOrientation.PORTRAIT, phonePortrait.orientation)
        assertTrue(phonePortrait.usesVerticalNavigation)
        assertTrue(phonePortrait.usesIconOnlyNavigation)
        assertEquals(72, phonePortrait.railWidthDp)

        val shortPhonePortrait = spec(320, 432, 1f)
        assertTrue(shortPhonePortrait.isShortPortrait)
    }

    @Test
    fun narrowLandscapeUsesAnIconRailInsteadOfDeviceSpecificFallbacks() {
        val narrowLandscape = spec(480, 320, 1f)

        assertEquals(HostOrientation.LANDSCAPE, narrowLandscape.orientation)
        assertTrue(narrowLandscape.usesVerticalNavigation)
        assertTrue(narrowLandscape.usesIconOnlyNavigation)
        assertEquals(72, narrowLandscape.railWidthDp)
        assertTrue(narrowLandscape.isCompact)
    }

    @Test
    fun categoryLabelsUseTheirMeasuredWidthInTheSameWindow() {
        val window = spec(600, 960, 1f)
        val shortLabels = window.copy(railLabelWidthDp = 84)
        val longLabels = window.copy(railLabelWidthDp = 120)
        assertFalse(shortLabels.usesIconOnlyNavigation)
        assertEquals(84, shortLabels.railWidthDp)
        assertTrue(longLabels.usesIconOnlyNavigation)
        assertEquals(72, longLabels.railWidthDp)
    }

    @Test
    fun everyWindowKeepsTheRailAndOnlyTheLabelsDisappear() {
        listOf(
            spec(320, 480, 1f),
            spec(360, 640, 1f),
            spec(600, 960, 1f),
            spec(800, 480, 1f),
            spec(1_920, 720, 1f),
        ).forEach { window ->
            assertTrue(
                "vertical navigation must be unconditional at ${window.widthDp}x${window.heightDp}",
                window.usesVerticalNavigation,
            )
            assertTrue(window.railWidthDp >= 72)
            assertEquals(
                window.railWidthDp < 96,
                window.usesIconOnlyNavigation,
            )
        }
    }

    @Test
    fun threePaneContentRequiresRoomForAFullDetailRow() {
        val narrow = spec(800, 480, 1f)
        val wide = spec(1_920, 720, 1f)

        assertFalse(narrow.usesThreePaneContent)
        assertTrue(wide.usesThreePaneContent)
        assertTrue(
            "detail pane ${wide.detailPaneWidthDp}dp must hold a full GKUI row",
            wide.detailPaneWidthDp >= 1_054,
        )
        val boundary = (800..1_920).first { spec(it, 720, 1f).usesThreePaneContent }
        assertFalse(spec(boundary - 1, 720, 1f).usesThreePaneContent)
        (boundary..1_920).forEach { width ->
            val detail = spec(width, 720, 1f).detailPane()
            assertTrue(detail.settingsWorkspaceWidthDp - 2 * detail.contentHorizontalPaddingDp >= 520)
        }
    }

    @Test
    fun twoColumnsDependOnRemainingContentWidthInEitherOrientation() {
        // The two-column decision follows the remaining width after the rail, so the boundary
        // moves with the rail width rather than sitting at a fixed window size.
        val narrow = spec(1_120, 900, 1f)
        val wide = spec(1_300, 900, 1f)
        val widePortrait = spec(1_300, 1_600, 1f)

        assertFalse(narrow.usesTwoColumnContent)
        assertTrue(wide.usesTwoColumnContent)
        assertTrue(widePortrait.usesTwoColumnContent)
    }

    @Test
    fun theSameLogicalWindowProducesTheSameLayoutAtEveryDensity() {
        val reference = specFromDp(992, 1_323, 1f)

        listOf(1.5f, 2f, 3f, 4f).forEach { density ->
            assertEquals(reference.layoutKey, specFromDp(992, 1_323, density).layoutKey)
        }
    }

    @Test
    fun rotationAndResizeSequenceProducesTheExpectedIndependentDecisions() {
        val phonePortrait = specFromDp(360, 640, 1f)
        val phoneLandscape = specFromDp(640, 360, 1f)
        val tabletPortrait = specFromDp(992, 1_323, 1f)
        val ultraWideLandscape = specFromDp(1_920, 720, 1f)

        assertTrue(phonePortrait.usesVerticalNavigation)
        assertTrue(phonePortrait.usesIconOnlyNavigation)
        assertTrue(phoneLandscape.usesVerticalNavigation)
        assertTrue(phoneLandscape.isShortLandscape)
        assertTrue(tabletPortrait.usesVerticalNavigation)
        assertFalse(tabletPortrait.usesTwoColumnContent)
        assertTrue(ultraWideLandscape.usesTwoColumnContent)
        assertEquals(
            4,
            setOf(
                phonePortrait.layoutKey,
                phoneLandscape.layoutKey,
                tabletPortrait.layoutKey,
                ultraWideLandscape.layoutKey,
            ).size,
        )
    }

    @Test
    fun waitingTypographyAdaptsToLogicalDisplayClass() {
        val shortPortrait = specFromDp(360, 540, 3f)
        val portrait = specFromDp(360, 640, 3f)
        val shortLandscape = specFromDp(640, 360, 3f)
        val landscape = specFromDp(1_280, 720, 1f)

        assertEquals(22f, shortPortrait.waitingTypography(false).stageSizeSp)
        assertEquals(24f, portrait.waitingTypography(false).stageSizeSp)
        assertEquals(26f, shortLandscape.waitingTypography(false).stageSizeSp)
        assertEquals(30f, landscape.waitingTypography(false).stageSizeSp)
        assertTrue(
            shortLandscape.waitingTypography(true).stageSizeSp <
                shortLandscape.waitingTypography(false).stageSizeSp,
        )
        assertEquals(
            portrait.waitingTypography(false),
            specFromDp(360, 640, 1.5f).waitingTypography(false),
        )
    }

    @Test
    fun continuousWindowSweepPreservesLayoutInvariants() {
        val densities = listOf(1f, 1.5f, 2f, 3f, 4f)
        for (widthDp in 320..2_560 step 64) {
            for (heightDp in 320..1_600 step 80) {
                densities.forEach { density ->
                    val spec = specFromDp(widthDp, heightDp, density)
                    assertEquals(
                        widthDp <= heightDp,
                        spec.orientation == HostOrientation.PORTRAIT,
                    )
                    assertTrue(spec.navigationRowHeightDp >= 44)
                    assertTrue(spec.toolbarHeightDp >= 44)
                    assertTrue(spec.actionBarHeightDp >= 44)

                    if (spec.usesVerticalNavigation) {
                        assertTrue(spec.railWidthDp in 72..160)
                        assertTrue(
                            spec.widthDp -
                                spec.railWidthDp -
                                spec.contentHorizontalPaddingDp * 2 > 0f,
                        )
                    }

                    if (spec.usesIconOnlyNavigation) {
                        assertEquals(72, spec.railWidthDp)
                        assertTrue(spec.widthDp < 600f)
                    }

                    if (spec.usesTwoColumnContent) {
                        val availableContentWidth =
                            spec.widthDp -
                                spec.railWidthDp -
                                spec.contentHorizontalPaddingDp * 2
                        assertTrue(availableContentWidth >= 975.5f)
                    }
                }
            }
        }
    }

    private fun spec(
        widthPixels: Int,
        heightPixels: Int,
        density: Float,
    ): HostLayoutSpec = HostLayoutSpec.resolve(widthPixels, heightPixels, density)

    private fun specFromDp(
        widthDp: Int,
        heightDp: Int,
        density: Float,
    ): HostLayoutSpec = spec(
        widthPixels = (widthDp * density).roundToInt(),
        heightPixels = (heightDp * density).roundToInt(),
        density = density,
    )
}
