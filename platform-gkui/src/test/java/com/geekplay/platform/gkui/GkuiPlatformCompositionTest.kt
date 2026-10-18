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
                profile = GkuiHeadUnitProfiles.GEELY_E01,
                runtime = runtime(
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.OEM_VOICE_INPUT,
                HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS,
                HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT,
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
                profile = GkuiHeadUnitProfiles.GEELY_E01,
                runtime = runtime(
                    HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                    HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                    HeadUnitCapability.OEM_NAVIGATION_MIXING,
                    HeadUnitCapability.VEHICLE_STATUS,
                    HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL,
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            GkuiHeadUnitProfiles.GEELY_E01.declaredCapabilities,
            plan.enabledCapabilities,
        )
    }

    @Test
    fun e01DoesNotDeclareControllerReplacementWithoutARedistributablePayload() {
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = GkuiHeadUnitProfiles.GEELY_E01,
                runtime = runtime(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.OEM_VOICE_INPUT,
                HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS,
                HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
            plan.enabledCapabilities,
        )
        assertEquals(
            false,
            HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_RECOVERY in
                GkuiHeadUnitProfiles.GEELY_E01.declaredCapabilities,
        )
    }

    @Test
    fun anotherModelOnTheSameGkuiArchitectureReusesSharedComposition() {
        val futureModel = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.future-model.gkui"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("future-model"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = GkuiHeadUnitProfiles.GEELY_E01.capabilities.manufacturer,
                platform = GkuiHeadUnitProfiles.GEELY_E01.capabilities.platform,
            ),
            vehicleStatus = null,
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
                HeadUnitCapability.OEM_VOICE_INPUT,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
            ),
            plan.enabledCapabilities,
        )
    }

    @Test
    fun anotherGeelySystemCannotReuseGkuiAdaptersByManufacturerAlone() {
        val differentSystem = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.future-model.next-system"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("future-model"),
                systemFamily = HeadUnitSystemFamilyId("geely-next-system"),
            ),
        )
        val invalid = ResolvedHeadUnitProfile(
            profile = differentSystem,
            runtime = runtime(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(invalid)
        }
    }

    @Test
    fun modelEvidenceCannotEnableCapabilitiesThatTheModelDoesNotDeclare() {
        val sharedOnlyModel = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.shared-only.ge13"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("shared-only"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = GkuiHeadUnitProfiles.GEELY_E01.capabilities.manufacturer,
                platform = GkuiHeadUnitProfiles.GEELY_E01.capabilities.platform,
            ),
            vehicleStatus = null,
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
