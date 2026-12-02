package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitCapabilityProfile
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitProfileId
import com.geekplay.vehicle.HeadUnitProfiles
import com.geekplay.vehicle.HeadUnitPlatformArchitectureId
import com.geekplay.vehicle.HeadUnitSystemFamilyId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiHeadUnitPlatformRegistrationTest {
    @Test
    fun e01ModelNameCannotEnableModelAdaptersOnAnotherPlatformOrSystem() {
        listOf(
            e01Profile.copy(identity = e01Profile.identity.copy(
                platformArchitecture = HeadUnitPlatformArchitectureId("other-platform"),
            )),
            e01Profile.copy(identity = e01Profile.identity.copy(
                systemFamily = HeadUnitSystemFamilyId("other-system"),
            )),
        ).forEach { profile ->
            assertFalse(GkuiHeadUnitPlatformRegistration.supports(profile, HeadUnitCapability.VEHICLE_STATUS))
            assertFalse(GkuiHeadUnitPlatformRegistration.supports(profile, HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL))
        }
    }

    @Test
    fun sharedCapabilitiesFollowTheSystemFamilyWhileModelCapabilitiesStayExact() {
        val futureModel = e01Profile.copy(
            id = HeadUnitProfileId("geely.future.gkui"),
            identity = e01Profile.identity.copy(
                model = HeadUnitModelId("future"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer =
                    e01Profile.capabilities.manufacturer,
                platform =
                    e01Profile.capabilities.platform,
            ),
            vehicle = null,
        )

        assertTrue(
            GkuiHeadUnitPlatformRegistration.supports(
                futureModel,
                HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH,
            ),
        )
    }

    @Test
    fun platformCapabilitiesCanBeReusedWithoutInheritingE01ModelAdapters() {
        val anotherGe13Model = e01Profile.copy(
            id = HeadUnitProfileId("geely.other.ge13.gkui"),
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

        assertTrue(
            GkuiHeadUnitPlatformRegistration.supports(
                anotherGe13Model,
                HeadUnitCapability.OEM_NAVIGATION_MIXING,
            ),
        )
        assertFalse(
            GkuiHeadUnitPlatformRegistration.supports(
                anotherGe13Model,
                HeadUnitCapability.VEHICLE_STATUS,
            ),
        )
    }

    @Test
    fun unrelatedProfilesCannotClaimGkuiAdapters() {
        assertFalse(
            GkuiHeadUnitPlatformRegistration.supports(
                HeadUnitProfiles.STANDARD_ANDROID,
                HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE,
            ),
        )
    }
}
