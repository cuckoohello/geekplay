package com.geekplay.vehicle

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitCapabilityModelTest {
    @Test
    fun staticCapabilitiesComposeWithoutCrossingOwnershipScopes() {
        val profile = profile(
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = setOf(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE),
                platform = setOf(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
                model = setOf(HeadUnitCapability.VEHICLE_STATUS),
            ),
        )

        assertTrue(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE in profile.declaredCapabilities)
        assertTrue(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH in profile.declaredCapabilities)
        assertTrue(HeadUnitCapability.VEHICLE_STATUS in profile.declaredCapabilities)
        assertFalse(
            HeadUnitCapability.EXTERNAL_PROJECTION_CONTROLLER_MAINTENANCE in
                profile.declaredCapabilities,
        )
    }

    @Test
    fun runtimeEvidenceCanOnlyNarrowDeclaredCapabilities() {
        val resolved = ResolvedHeadUnitProfile(
            profile = profile(
                capabilities = HeadUnitCapabilityProfile(
                    manufacturer = setOf(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE),
                    platform = setOf(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
                ),
            ),
            runtime = HeadUnitRuntimeCapabilities(
                evidence = HeadUnitRuntimeEvidence(
                    setOf(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH),
                ),
            ),
        )

        resolved.requireRuntimeEvidenceDeclared()
        assertTrue(resolved.isAvailable(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE))
        assertTrue(resolved.isAvailable(HeadUnitCapability.EXTERNAL_WIRELESS_BLUETOOTH))
        assertFalse(resolved.isAvailable(HeadUnitCapability.OEM_PRIVATE_SOFT_AP_CONTROL))
    }

    @Test
    fun runtimeEvidenceCannotInventAModelCapability() {
        val resolved = ResolvedHeadUnitProfile(
            profile = profile(),
            runtime = HeadUnitRuntimeCapabilities(
                evidence = HeadUnitRuntimeEvidence(
                    setOf(HeadUnitCapability.VEHICLE_STATUS),
                ),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            resolved.requireRuntimeEvidenceDeclared()
        }
    }

    @Test
    fun duplicateOwnershipIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitCapabilityProfile(
                manufacturer = setOf(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE),
                platform = setOf(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE),
            )
        }
    }

    private fun profile(
        capabilities: HeadUnitCapabilityProfile = HeadUnitCapabilityProfile(),
    ): HeadUnitProfile =
        HeadUnitProfile(
            id = HeadUnitProfileId("test.profile"),
            identity = HeadUnitIdentity(
                manufacturer = HeadUnitManufacturerId("test"),
                platformArchitecture = HeadUnitPlatformArchitectureId("test-arch"),
                model = HeadUnitModelId("test-model"),
                systemFamily = HeadUnitSystemFamilyId("test-system"),
            ),
            capabilities = capabilities,
        )
}
