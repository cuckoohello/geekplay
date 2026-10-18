package com.geekplay.platform.byd

import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class BydHeadUnitPlatformRegistrationTest {
    @Test
    fun registrationOwnsTheBydBuildRoute() {
        assertEquals(
            setOf(HeadUnitPlatformRouteKey.require("BYD", "BYD-AUTO")),
            BydHeadUnitPlatformRegistration.routeKeys,
        )
    }

    @Test
    fun mainScreenProfileNeedsNoPrivateCapabilityAdapter() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(BydHeadUnitProfiles.TANG_2024_DILINK_5),
            BydHeadUnitPlatformRegistration,
        )

        assertEquals(emptySet<HeadUnitCapability>(), plan.enabledCapabilities)
    }
}
