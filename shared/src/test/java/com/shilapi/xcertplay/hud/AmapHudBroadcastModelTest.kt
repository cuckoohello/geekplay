package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Test

class AmapHudBroadcastModelTest {
    @Test
    fun mapsEveryAppleManeuverForRightHandTraffic() {
        assertMappings(
            drivingSide = 0,
            expectedIcons = intArrayOf(
                1, 2, 3, 9, 8, 20, 11, 12, 20, 20,
                15, 1, 15, 4, 5, 20, 20, 20, 8, 11,
                2, 3, 4, 5, 15, 15, 8, 15, 11, 11,
                11, 11, 11, 11, 11, 11, 11, 11, 11, 11,
                11, 11, 11, 11, 11, 11, 11, 6, 7, 4,
                5, 20, 4, 5,
            ),
        )
    }

    @Test
    fun mapsEveryAppleManeuverForLeftHandTraffic() {
        assertMappings(
            drivingSide = 1,
            expectedIcons = intArrayOf(
                1, 2, 3, 9, 19, 20, 17, 18, 20, 20,
                15, 1, 15, 4, 5, 20, 20, 20, 19, 17,
                2, 3, 4, 5, 15, 15, 19, 15, 17, 17,
                17, 17, 17, 17, 17, 17, 17, 17, 17, 17,
                17, 17, 17, 17, 17, 17, 17, 6, 7, 4,
                5, 20, 4, 5,
            ),
        )
    }

    @Test
    fun mapsAllNineteenRoundaboutExitOrdinals() {
        for (appleType in 0..53) {
            val expectedExit = if (appleType in 28..46) appleType - 27 else 0
            assertEquals(
                "appleType=$appleType",
                expectedExit,
                AmapManeuverIcons.roundaboutExit(appleType),
            )
        }
    }

    @Test
    fun doesNotUseWaypointIconWithoutAnAppleWaypointManeuver() {
        for (drivingSide in 0..1) {
            val mappedIcons = (0..53).map { AmapManeuverIcons.icon(it, drivingSide) }
            assertEquals(false, mappedIcons.contains(10))
        }
    }

    @Test
    fun unknownManeuverUsesNeutralIcon() {
        assertEquals(1, AmapManeuverIcons.icon(255, 0))
        assertEquals(1, AmapManeuverIcons.icon(255, 1))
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

        assertEquals(4, model.icon)
        assertEquals(0, model.roundaboutExit)
        assertEquals("Second Street", model.nextRoad)
        assertEquals(97, model.nextDistanceMeters)
        assertEquals(1_966, model.destinationDistanceMeters)
        assertEquals(458, model.etaSeconds)
    }

    private fun assertMappings(drivingSide: Int, expectedIcons: IntArray) {
        assertEquals("fixture must cover Apple types 0..53", 54, expectedIcons.size)
        expectedIcons.forEachIndexed { appleType, expectedIcon ->
            assertEquals(
                "appleType=$appleType drivingSide=$drivingSide",
                expectedIcon,
                AmapManeuverIcons.icon(appleType, drivingSide),
            )
        }
    }
}
