package com.geekplay.platform.android.navigation

import android.app.Application
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationManeuver
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AmapStandardBroadcastNavigationGuidanceSinkTest {
    @Test
    fun publishesStartGuidanceAndClearUsingAmapContract() {
        val application = RuntimeEnvironment.getApplication() as Application
        val sink = AmapStandardBroadcastNavigationGuidanceSink(application)

        sink.showGuidance(
            NavigationGuidance(
                maneuver = NavigationManeuver.TURN_LEFT,
                nextRoad = "Test Road",
                distanceToNextManeuverMeters = 120,
                remainingDistanceMeters = 4_500,
                remainingTimeSeconds = 600,
            ),
        )
        sink.clear()

        val broadcasts = shadowOf(application).broadcastIntents
        assertEquals(3, broadcasts.size)
        assertEquals("AUTONAVI_STANDARD_BROADCAST_SEND", broadcasts[0].action)
        assertEquals(10019, broadcasts[0].getIntExtra("KEY_TYPE", -1))
        assertEquals(8, broadcasts[0].getIntExtra("EXTRA_STATE", -1))
        assertEquals(10001, broadcasts[1].getIntExtra("KEY_TYPE", -1))
        assertEquals(2, broadcasts[1].getIntExtra("ICON", -1))
        assertEquals(120, broadcasts[1].getIntExtra("SEG_REMAIN_DIS", -1))
        assertEquals("Test Road", broadcasts[1].getStringExtra("NEXT_ROAD_NAME"))
        assertEquals(4_500, broadcasts[1].getIntExtra("ROUTE_REMAIN_DIS", -1))
        assertEquals(600, broadcasts[1].getIntExtra("ROUTE_REMAIN_TIME", -1))
        assertEquals(10019, broadcasts[2].getIntExtra("KEY_TYPE", -1))
        assertEquals(9, broadcasts[2].getIntExtra("EXTRA_STATE", -1))
    }

    @Test
    fun duplicateGuidanceIsIdempotentAndCarLifeUsesItsOwnVocabulary() {
        val application = RuntimeEnvironment.getApplication() as Application
        val sink = AmapStandardBroadcastNavigationGuidanceSink(application)
        val guidance = NavigationGuidance(
            maneuver = NavigationManeuver.TURN_LEFT,
        )

        sink.showGuidance(guidance)
        sink.showGuidance(guidance)

        val broadcasts = shadowOf(application).broadcastIntents
        assertEquals(2, broadcasts.size)
        assertEquals(2, broadcasts[1].getIntExtra("ICON", -1))
    }
}
