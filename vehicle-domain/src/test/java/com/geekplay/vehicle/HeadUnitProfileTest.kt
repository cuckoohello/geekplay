package com.geekplay.vehicle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class HeadUnitProfileTest {
    @Test
    fun standardAndroidProfileHasNoOemFeatures() {
        val profile = HeadUnitProfiles.STANDARD_ANDROID

        assertEquals("android.standard", profile.id.value)
        assertEquals("android-public", profile.identity.platformArchitecture.value)
        assertEquals(HeadUnitOrientation.ADAPTIVE, profile.display.orientation)
        assertEquals(null, profile.presentation.defaultVehicleName)
        assertFalse(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE in profile.declaredCapabilities)
        assertFalse(
            HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE in
                profile.declaredCapabilities,
        )
    }

    @Test
    fun identifiersRejectBlankOrUntrimmedValues() {
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitProfileId("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitModelId(" E01")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitPresentationProfile(defaultVehicleName = " GEELY")
        }
    }
}
