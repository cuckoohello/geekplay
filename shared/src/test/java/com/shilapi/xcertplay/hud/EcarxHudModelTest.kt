package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Test

class EcarxHudModelTest {
    @Test
    fun mapsCommonAppleManeuversToAmapIcons() {
        assertEquals(1, AmapManeuverIcons.icon(1, 0))
        assertEquals(2, AmapManeuverIcons.icon(2, 0))
        assertEquals(3, AmapManeuverIcons.icon(13, 0))
        assertEquals(4, AmapManeuverIcons.icon(14, 0))
        assertEquals(4, AmapManeuverIcons.icon(49, 0))
        assertEquals(5, AmapManeuverIcons.icon(50, 0))
        assertEquals(7, AmapManeuverIcons.icon(47, 0))
        assertEquals(8, AmapManeuverIcons.icon(48, 0))
        assertEquals(11, AmapManeuverIcons.icon(3, 0))
    }

    @Test
    fun mapsTrafficSideSensitiveManeuvers() {
        assertEquals(9, AmapManeuverIcons.icon(4, 0))
        assertEquals(10, AmapManeuverIcons.icon(4, 1))
    }

    @Test
    fun mapsRoundaboutExitUsingDrivingSideAndExitOrdinal() {
        assertEquals(11, AmapManeuverIcons.icon(28, 0))
        assertEquals(17, AmapManeuverIcons.icon(37, 1))
        assertEquals(1, AmapManeuverIcons.roundaboutExit(28))
        assertEquals(10, AmapManeuverIcons.roundaboutExit(37))
        assertEquals(0, AmapManeuverIcons.roundaboutExit(38))
    }

    @Test
    fun unknownManeuverUsesNeutralIcon() {
        assertEquals(1, AmapManeuverIcons.icon(255, 0))
    }

    @Test
    fun activeModelCarriesHudFieldsWithoutInventingRouteData() {
        val model = AmapNavigationInfo.active(
            RouteGuidance(
                distanceToNextManeuverMeters = 97,
                maneuverType = 13,
                drivingSide = 0,
                road = "Second Street",
                remainingSeconds = 458,
                remainingMeters = 1_966,
            ),
        )

        assertEquals(3, model.icon)
        assertEquals(0, model.roundaboutExit)
        assertEquals("Second Street", model.nextRoad)
        assertEquals(97, model.nextDistanceMeters)
        assertEquals(1_966, model.destinationDistanceMeters)
        assertEquals(458, model.etaSeconds)
    }
}
