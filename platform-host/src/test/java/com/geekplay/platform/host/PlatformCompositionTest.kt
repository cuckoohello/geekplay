package com.geekplay.platform.host

import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlatformCompositionTest {
    @Test
    fun standardAndroidUsesOnlyPublicAdapters() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(HeadUnitProfiles.STANDARD_ANDROID),
        )

        assertEquals(emptySet<HeadUnitCapability>(), plan.enabledCapabilities)
    }

    @Test
    fun unsupportedPlatformCapabilityCannotSilentlyFallback() {
        val invalid = ResolvedHeadUnitProfile(
            profile = HeadUnitProfiles.STANDARD_ANDROID,
            runtime = HeadUnitRuntimeCapabilities(
                HeadUnitRuntimeEvidence(
                    setOf(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
                ),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(invalid)
        }
    }
}
