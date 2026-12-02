package com.geekplay.platform.byd

import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.profiles.ShippedHeadUnitProfiles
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
        val profile = requireNotNull(ShippedHeadUnitProfiles.profileFor(HeadUnitBuildIdentity(
            manufacturer = "BYD",
            brand = "BYD",
            model = "Tang DM-i",
            product = "DiLink5.0",
            device = "IVI",
            fingerprint = "BYD-AUTO/IVI/IVI:13/build:user/release-keys",
            display = "DiLink 5.0",
            apiLevel = 33,
        )))
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(profile),
            BydHeadUnitPlatformRegistration,
        )

        assertEquals(emptySet<HeadUnitCapability>(), plan.enabledCapabilities)
    }
}
