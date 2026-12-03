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
        val e01 = e01Profile.capabilities

        assertTrue(e01.manufacturer.isEmpty())
        assertTrue(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE in e01.model)
        assertTrue(e01.systemFamily.isEmpty())
        assertEquals(
            "GEELY",
            e01Profile.presentation.defaultVehicleName,
        )
        assertEquals(
            setOf(
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
            e01.platform,
        )
        assertTrue(HeadUnitCapability.VEHICLE_STATUS in e01.model)
        assertTrue(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL in e01.model)
        assertTrue(HeadUnitCapability.OEM_NAVIGATION_MIXING in e01.model)
        assertTrue(HeadUnitCapability.HUD_NAVIGATION in e01.model)
        assertTrue(HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE in e01.model)
    }

    @Test
    fun anotherGe13ModelCanReuseOnlyDeclaredPlatformCapabilities() {
        val future = e01Profile.copy(
            id = HeadUnitProfileId("geely.future.gkui"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("future"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = e01Profile.capabilities.manufacturer,
                platform = e01Profile.capabilities.platform,
            ),
            vehicle = null,
        )
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(
                profile = future,
                runtime = HeadUnitRuntimeCapabilities(
                    evidence = HeadUnitRuntimeEvidence(
                        setOf(
                            HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
                        ),
                    ),
                ),
            ),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            setOf(
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
            plan.enabledCapabilities,
        )
        assertFalse(HeadUnitCapability.VEHICLE_STATUS in plan.enabledCapabilities)
    }

    @Test
    fun anotherGe13ModelDoesNotInheritE01ModelCapabilities() {
        val otherModel = e01Profile.copy(
            id = HeadUnitProfileId("geely.other.ge13"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("other"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer =
                    e01Profile.capabilities.manufacturer,
                systemFamily =
                    e01Profile.capabilities.systemFamily,
                platform =
                    e01Profile.capabilities.platform,
            ),
            vehicle = null,
        )
        val plan = compileHeadUnitPlatformPlan(
            ResolvedHeadUnitProfile(profile = otherModel),
            GkuiHeadUnitPlatformRegistration,
        )

        assertEquals(
            emptySet<HeadUnitCapability>(),
            plan.enabledCapabilities,
        )
        assertFalse(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE in otherModel.declaredCapabilities)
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
        val unrelated = e01Profile.copy(
            id = HeadUnitProfileId("geely.future.other-system"),
            identity = e01Profile.identity.copy(
                systemFamily = HeadUnitSystemFamilyId("other-system"),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            compileHeadUnitPlatformPlan(ResolvedHeadUnitProfile(unrelated), GkuiHeadUnitPlatformRegistration)
        }
    }
}
