package com.geekplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DisplayGeometryTest {
    @Test
    fun displaySizeRejectsNonPositiveDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            DisplaySize(0, 720)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DisplaySize(1_280, -1)
        }
    }

    @Test
    fun displayAreaRejectsEmptyOrInvertedCoordinates() {
        assertThrows(IllegalArgumentException::class.java) {
            DisplayArea(left = 10, top = 20, right = 10, bottom = 40)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DisplayArea(left = 10, top = 20, right = 40, bottom = 19)
        }
    }

    @Test
    fun fullAreaUsesHalfOpenDisplayCoordinates() {
        val area = DisplayArea.full(DisplaySize(1_920, 1_080))

        assertEquals(DisplayArea(0, 0, 1_920, 1_080), area)
        assertEquals(1_920, area.widthPixels)
        assertEquals(1_080, area.heightPixels)
    }

    @Test
    fun clampPreservesANonEmptyAreaInsideTheDisplay() {
        val clamped = DisplayArea(1_900, 1_000, 2_100, 1_200)
            .clampTo(DisplaySize(1_920, 1_080))

        assertEquals(DisplayArea(1_900, 1_000, 1_920, 1_080), clamped)
    }

    @Test
    fun scalePreservesRatiosAcrossExactRoundTrip() {
        val source = DisplaySize(2_400, 1_600)
        val editor = DisplaySize(1_200, 800)
        val original = DisplayArea(1_900, 1_000, 2_100, 1_200)

        val scaled = original.scaleFrom(source, editor)
        val restored = scaled.scaleFrom(editor, source)

        assertEquals(DisplayArea(950, 500, 1_050, 600), scaled)
        assertEquals(original, restored)
    }

    @Test
    fun scaleUsesRoundHalfUpPixelCoordinates() {
        val scaled = DisplayArea(1, 1, 2, 2).scaleFrom(
            source = DisplaySize(4, 4),
            target = DisplaySize(6, 6),
        )

        assertEquals(DisplayArea(2, 2, 3, 3), scaled)
    }
}
