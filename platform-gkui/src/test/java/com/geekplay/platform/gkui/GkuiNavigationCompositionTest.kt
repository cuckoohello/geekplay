package com.geekplay.platform.gkui

import com.geekplay.platform.host.HeadUnitPlatformRouteKey
import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import com.geekplay.vehicle.HeadUnitAudioProfile
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitCapabilityProfile
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitNavigationAudioProfile
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfileId
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.platform.android.audio.SpeechAudioRoutes
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun e01ProfileSuppliesAudioRoutesAndHud() {
        val composition = compose(e01Profile)
        assertNotNull(composition.projection.navigationGuidanceSink)
        assertEquals(SpeechAudioRoutes(assistant = 9, phone = 6), composition.projection.speechAudioRoutes)
        assertEquals(HeadUnitNavigationAudioProfile(10, true), composition.resolvedProfile.profile.audio.navigation)
        assertEquals(HeadUnitNetworkMode.MANUAL_HOTSPOT, composition.projection.headUnitHotspotMode)
        val withSoftAp = compose(e01Profile, HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL)
        assertEquals(HeadUnitNetworkMode.SYSTEM_HOTSPOT, withSoftAp.projection.headUnitHotspotMode)
    }

    @Test
    fun anotherGe13ProfileCanChooseDifferentAudioWithoutInheritingE01HudOrHotspot() {
        val e01 = e01Profile
        val other = e01.copy(
            id = HeadUnitProfileId("geely.test.ge13.gkui"),
            identity = e01.identity.copy(model = HeadUnitModelId("test")),
            capabilities = HeadUnitCapabilityProfile(),
            vehicle = null,
            audio = HeadUnitAudioProfile(assistantStreamType = 8),
        )
        val composition = compose(other)
        assertEquals(SpeechAudioRoutes(assistant = 8), composition.projection.speechAudioRoutes)
        assertNull(composition.projection.navigationGuidanceSink)
        assertEquals(HeadUnitNetworkMode.MANUAL_HOTSPOT, composition.projection.headUnitHotspotMode)
    }

    private fun compose(profile: HeadUnitProfile, vararg available: HeadUnitCapability) =
        GkuiHeadUnitPlatformRegistration.materialize(
            application = RuntimeEnvironment.getApplication(),
            plan = compileHeadUnitPlatformPlan(
                resolved = ResolvedHeadUnitProfile(
                    profile, HeadUnitRuntimeCapabilities(HeadUnitRuntimeEvidence(available.toSet())),
                ),
                registration = GkuiHeadUnitPlatformRegistration,
            ),
            recoverySupports = com.geekplay.recovery.ProjectionRecoveryProtocolSupportCatalog.EMPTY,
        )
}
