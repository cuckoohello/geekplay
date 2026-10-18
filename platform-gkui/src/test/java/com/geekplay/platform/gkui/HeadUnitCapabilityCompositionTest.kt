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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitCapabilityCompositionTest {
    @Test
    fun gkuiCapabilitiesAreOwnedByTheirActualHierarchyLevel() {
        val e01 = GkuiHeadUnitProfiles.GEELY_E01.capabilities

        assertEquals(
            setOf(HeadUnitCapability.OEM_VOICE_INPUT),
            e01.manufacturer,
        )
        assertTrue(e01.systemFamily.isEmpty())
        assertEquals(
            "GEELY",
            GkuiHeadUnitProfiles.GEELY_E01.presentation.defaultVehicleName,
        )
        assertEquals(
            setOf(
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                HeadUnitCapability.OEM_NAVIGATION_MIXING,
            ),
            e01.platform,
        )
        assertTrue(HeadUnitCapability.VEHICLE_STATUS in e01.model)
        assertTrue(HeadUnitCapability.CENTER_CONSOLE_MEDIA_INPUT in e01.model)
    }

    @Test
    fun anotherGe13ModelCanReuseOnlyDeclaredPlatformCapabilities() {
        val future = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.future.gkui"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("future"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = GkuiHeadUnitProfiles.GEELY_E01.capabilities.manufacturer,
                platform = GkuiHeadUnitProfiles.GEELY_E01.capabilities.platform,
            ),
            vehicleStatus = null,
        )
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = future,
                runtime = HeadUnitRuntimeCapabilities(
                    evidence = HeadUnitRuntimeEvidence(
                        setOf(
                            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                            HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL,
                        ),
                    ),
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
        assertFalse(HeadUnitCapability.VEHICLE_STATUS in plan.enabledCapabilities)
    }

    @Test
    fun anotherGe13ModelDoesNotInheritE01ModelCapabilities() {
        val otherModel = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.other.ge13"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("other"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer =
                    GkuiHeadUnitProfiles.GEELY_E01.capabilities.manufacturer,
                systemFamily =
                    GkuiHeadUnitProfiles.GEELY_E01.capabilities.systemFamily,
                platform =
                    GkuiHeadUnitProfiles.GEELY_E01.capabilities.platform,
            ),
            vehicleStatus = null,
        )
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(profile = otherModel),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(HeadUnitCapability.OEM_VOICE_INPUT),
            plan.enabledCapabilities,
        )
        assertTrue(
            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH in
                otherModel.declaredCapabilities,
        )
        assertFalse(
            HeadUnitCapability.VEHICLE_STATUS in otherModel.declaredCapabilities,
        )
    }

    @Test
    fun anotherSystemFamilyCannotClaimGkuiAdapters() {
        val unrelated = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.future.other-system"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                systemFamily = HeadUnitSystemFamilyId("other-system"),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(ResolvedHeadUnitProfile(unrelated))
        }
    }
}
