package com.geekplay.platform.gkui

import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.navigation.NoOpNavigationGuidanceSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GkuiNavigationCompositionTest {
    @Test
    fun registrationOwnsTheNeusoftGkuiBuildRoute() {
        assertEquals(
            setOf(HeadUnitPlatformRouteKey.require("NEUSOFT", "NEUSOFT")),
            GkuiHeadUnitPlatformRegistration.routeKeys,
        )
    }

    @Test
    fun everyResolvedGkuiUsesStandardAmapBroadcastWithoutModelCapability() {
        val plan = compileHeadUnitPlatformPlan(
            resolved = ResolvedHeadUnitProfile(GkuiHeadUnitProfiles.GEELY_E01),
            registration = GkuiHeadUnitPlatformRegistration,
        )

        val composition = GkuiHeadUnitPlatformRegistration.materialize(
            application = RuntimeEnvironment.getApplication(),
            plan = plan,
            recoverySupports =
                com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog.EMPTY,
        )

        assertNotSame(
            NoOpNavigationGuidanceSink,
            composition.projection.navigationGuidanceSink,
        )
    }
}
