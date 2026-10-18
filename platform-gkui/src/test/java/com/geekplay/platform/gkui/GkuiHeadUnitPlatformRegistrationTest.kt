package com.geekplay.platform.gkui

import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.HeadUnitCapabilityProfile
import com.geekplay.vehicle.HeadUnitModelId
import com.geekplay.vehicle.HeadUnitProfileId
import com.geekplay.vehicle.HeadUnitProfiles
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiHeadUnitPlatformRegistrationTest {
    @Test
    fun sharedCapabilitiesFollowTheSystemFamilyWhileModelCapabilitiesStayExact() {
        val futureModel = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.future.gkui"),
            identity = GkuiHeadUnitProfiles.GEELY_E01.identity.copy(
                model = HeadUnitModelId("future"),
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer =
                    GkuiHeadUnitProfiles.GEELY_E01.capabilities.manufacturer,
                platform =
                    GkuiHeadUnitProfiles.GEELY_E01.capabilities.platform,
            ),
            vehicleStatus = null,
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
        val anotherGe13Model = GkuiHeadUnitProfiles.GEELY_E01.copy(
            id = HeadUnitProfileId("geely.other.ge13.gkui"),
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

        assertTrue(
            GkuiHeadUnitPlatformRegistration.supports(
                anotherGe13Model,
                HeadUnitCapability.OEM_NAVIGATION_MIXING,
            ),
        )
        assertFalse(
            GkuiHeadUnitPlatformRegistration.supports(
                anotherGe13Model,
                HeadUnitCapability.READ_ONLY_PLATFORM_DIAGNOSTICS,
            ),
        )
    }

    @Test
    fun unrelatedProfilesCannotClaimGkuiAdapters() {
        assertFalse(
            GkuiHeadUnitPlatformRegistration.supports(
                HeadUnitProfiles.STANDARD_ANDROID,
                HeadUnitCapability.OEM_VOICE_INPUT,
            ),
        )
    }
}
