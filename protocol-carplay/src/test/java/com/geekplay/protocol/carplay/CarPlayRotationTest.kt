package com.geekplay.protocol.carplay

import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayRotationTest {
    @Test
    fun navigationBarKeepsItsEdgesAcrossRotation() {
        val layout = CarPlayRotationPlanner.plan(
            window = DisplaySize(1_920, 1_008),
            fullDisplay = DisplaySize(1_920, 1_080),
            displayScaleTenths = 10,
        )

        assertEquals(1_920, layout.canvasSide)
        assertEquals(DisplaySize(1_920, 1_008), layout.landscapeArea)
        assertEquals(DisplaySize(1_122, 1_920), layout.portraitArea)
        assertEquals(CarPlayRotationLayout.LANDSCAPE_INDEX, layout.initialViewArea)
    }

    @Test
    fun portraitStartupProducesTheSameTwoAreas() {
        val landscape = CarPlayRotationPlanner.plan(
            window = DisplaySize(1_920, 1_008),
            fullDisplay = DisplaySize(1_920, 1_080),
            displayScaleTenths = 10,
        )
        val portrait = CarPlayRotationPlanner.plan(
            window = DisplaySize(1_080, 1_848),
            fullDisplay = DisplaySize(1_080, 1_920),
            displayScaleTenths = 10,
        )

        assertEquals(landscape.landscapeArea, portrait.landscapeArea)
        assertEquals(landscape.portraitArea, portrait.portraitArea)
        assertEquals(CarPlayRotationLayout.PORTRAIT_INDEX, portrait.initialViewArea)
    }

    @Test
    fun displayScaleAppliesToCanvasAndBothAreas() {
        val layout = CarPlayRotationPlanner.plan(
            window = DisplaySize(1_920, 1_008),
            fullDisplay = DisplaySize(1_920, 1_080),
            displayScaleTenths = 5,
        )

        assertEquals(960, layout.canvasSide)
        assertEquals(DisplaySize(960, 504), layout.landscapeArea)
        assertEquals(DisplaySize(560, 960), layout.portraitArea)
    }

    @Test
    fun rectangularDecoderBudgetCanBeProbedForSmallerSquare() {
        assertTrue(fitsSquarePixelBudget(1_920, 4_096, 2_160))
        assertFalse(fitsSquarePixelBudget(2_560, 1_920, 1_080))
        assertFalse(fitsSquarePixelBudget(4_098, 4_096, 4_096))
    }
}
