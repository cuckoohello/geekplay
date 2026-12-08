package com.geekplay.platform.gkui

import com.geekplay.platform.host.compileHeadUnitPlatformPlan
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitCapabilityProfile
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitProfileId
import com.geekplay.vehicle.HeadUnitRuntimeCapabilities
import com.geekplay.vehicle.HeadUnitRuntimeEvidence
import com.geekplay.vehicle.HeadUnitSystemFamilyId
import com.geekplay.vehicle.ResolvedHeadUnitProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GkuiPlatformCompositionTest {
    @Test
    fun e01KeepsStaticModelAdaptersWhileRuntimeGatesPrivatePlatformAdapters() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = e01Profile,
                runtime = runtime(
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
                HeadUnitCapability.HUD_NAVIGATION,
                HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
            ),
            plan.enabledCapabilities,
        )
    }

    @Test
    fun e01AddsOnlyItsModelSpecificAdapters() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = e01Profile,
                runtime = runtime(
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                    HeadUnitCapability.OEM_NAVIGATION_MIXING,
                    HeadUnitCapability.VEHICLE_STATUS,
                    HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
                    HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE,
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            e01Profile.declaredCapabilities,
            plan.enabledCapabilities,
        )
    }

    @Test
    fun e01WithoutRuntimeRootEvidenceKeepsRecoveryUnavailable() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = e01Profile,
                runtime = runtime(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
                HeadUnitCapability.HUD_NAVIGATION,
                HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
            plan.enabledCapabilities,
        )
    }

    @Test
    fun anotherModelCanDeclareAndReuseTheGkuiHotspotImplementation() {
        val futureModel = e01Profile.copy(
            id = HeadUnitProfileId("geely.future-model.gkui"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("future-model"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = e01Profile.capabilities.manufacturer,
                platform = e01Profile.capabilities.platform,
                model = setOf(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL),
            ),
            vehicle = null,
        )

        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = futureModel,
                runtime = runtime(
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
            ),
            plan.enabledCapabilities,
        )
    }

    @Test
    fun anotherGeelySystemCannotReuseGkuiAdaptersByManufacturerAlone() {
        val differentSystem = e01Profile.copy(
            id = HeadUnitProfileId("geely.future-model.next-system"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("future-model"),
                systemFamily = HeadUnitSystemFamilyId("geely-next-system"),
            ),
        )
        val invalid = ResolvedHeadUnitProfile(
            profile = differentSystem,
            runtime = runtime(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(invalid, GkuiHeadUnitPlatformRegistration)
        }
    }

    @Test
    fun modelEvidenceCannotEnableCapabilitiesThatTheModelDoesNotDeclare() {
        val sharedOnlyModel = e01Profile.copy(
            id = HeadUnitProfileId("geely.shared-only.ge13"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("shared-only"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = e01Profile.capabilities.manufacturer,
                platform = e01Profile.capabilities.platform,
            ),
            vehicle = null,
        )
        val invalid = ResolvedHeadUnitProfile(
            profile = sharedOnlyModel,
            runtime = runtime(
                HeadUnitCapability.VEHICLE_STATUS,
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(
                invalid,
                GkuiHeadUnitPlatformRegistration,
            )
        }
    }

    private fun runtime(
        vararg capabilities: HeadUnitCapability,
    ): HeadUnitRuntimeCapabilities =
        HeadUnitRuntimeCapabilities(
            evidence = HeadUnitRuntimeEvidence(capabilities.toSet()),
        )
}
