package com.geekplay.ui.host

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostLayoutSpecTest {
    @Test
    fun representativeWindowsUseAvailableSpaceRatherThanDeviceIdentity() {
        val e01Landscape = spec(1_920, 720, 1f)
        assertEquals(HostOrientation.LANDSCAPE, e01Landscape.orientation)
        assertTrue(e01Landscape.usesVerticalNavigation)
        assertTrue(e01Landscape.usesTwoColumnContent)
        assertEquals(200, e01Landscape.railWidthDp)

        val compactHeadUnit = spec(800, 480, 1f)
        assertTrue(compactHeadUnit.usesVerticalNavigation)
        assertFalse(compactHeadUnit.usesTwoColumnContent)
        assertEquals(160, compactHeadUnit.railWidthDp)

        val highDensityPhoneLandscape = spec(1_920, 1_080, 3f)
        assertTrue(highDensityPhoneLandscape.isShortLandscape)
        assertTrue(highDensityPhoneLandscape.usesVerticalNavigation)
        assertTrue(highDensityPhoneLandscape.usesIconOnlyNavigation)
        assertEquals(72, highDensityPhoneLandscape.railWidthDp)

        val wideTabletPortrait = spec(1_860, 2_480, 1.875f)
        assertEquals(HostOrientation.PORTRAIT, wideTabletPortrait.orientation)
        assertTrue(wideTabletPortrait.usesVerticalNavigation)
        assertEquals(160, wideTabletPortrait.railWidthDp)

        val phonePortrait = spec(1_080, 1_920, 3f)
        assertEquals(HostOrientation.PORTRAIT, phonePortrait.orientation)
        assertFalse(phonePortrait.usesVerticalNavigation)
        assertEquals(0, phonePortrait.railWidthDp)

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
    fun twoColumnsDependOnRemainingContentWidthInEitherOrientation() {
        val justBelow = spec(1_199, 900, 1f)
        val atBoundary = spec(1_200, 900, 1f)
        val widePortrait = spec(1_200, 1_600, 1f)

        assertFalse(justBelow.usesTwoColumnContent)
        assertTrue(atBoundary.usesTwoColumnContent)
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

        assertFalse(phonePortrait.usesVerticalNavigation)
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
                        assertTrue(spec.railWidthDp in 72..200)
                        assertTrue(
                            spec.widthDp -
                                spec.railWidthDp -
                                spec.contentHorizontalPaddingDp * 2 > 0f,
                        )
                    } else {
                        assertEquals(0, spec.railWidthDp)
                        assertTrue(spec.isPortrait)
                        assertTrue(spec.widthDp < 600f)
                    }

                    if (spec.usesIconOnlyNavigation) {
                        assertTrue(spec.isLandscape)
                        assertTrue(
                            spec.widthDp < 520f || spec.isShortLandscape,
                        )
                        assertEquals(72, spec.railWidthDp)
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
