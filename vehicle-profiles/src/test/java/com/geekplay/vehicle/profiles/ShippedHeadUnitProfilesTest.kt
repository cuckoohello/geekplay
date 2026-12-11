package com.geekplay.vehicle.profiles

import com.geekplay.platform.host.HeadUnitBuildIdentity
import com.geekplay.vehicle.HeadUnitCapability
import com.geekplay.vehicle.VehicleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShippedHeadUnitProfilesTest {
    @Test
    fun exactBydTangDiLink5ImageSelectsMainScreenOnlyProfile() {
        val profile = requireNotNull(
            ShippedHeadUnitProfiles.profileFor(
                evidence(),
            ),
        )

        assertEquals("byd.tang-2024.dilink-5", profile.id.value)
        assertEquals(2_560, profile.display.referenceSize?.widthPixels)
        assertEquals(1_440, profile.display.referenceSize?.heightPixels)
        assertEquals(30, profile.performance.targetVideoFrameRate)
        assertEquals(100, profile.performance.mainMediaAudioBufferDurationMs)
        assertTrue(profile.declaredCapabilities.isEmpty())
        assertNull(profile.video.hevcEnabledByDefault)
        assertNull(profile.audio.media)
        assertEquals(false, profile.audio.downmixToMono)
    }

    @Test
    fun modelNameWithoutTrustedBydFirmwareIsRejected() {
        assertNull(
            ShippedHeadUnitProfiles.profileFor(
                evidence(
                    manufacturer = "unknown",
                    brand = "unknown",
                    product = "generic",
                    fingerprint = "generic/device/build",
                ),
            ),
        )
    }

    @Test
    fun otherBydModelsAndOlderDiLinkAreNotClaimed() {
        assertNull(ShippedHeadUnitProfiles.profileFor(evidence(model = "HAN")))
        assertNull(
            ShippedHeadUnitProfiles.profileFor(
                evidence(
                    product = "DiLink3.0",
                    fingerprint = "BYD-AUTO/DiLink3.0/device:10/build",
                    display = "DiLink 3.0",
                ),
            ),
        )
    }

    @Test
    fun exactE01BuildKeepsItsOwnAudioAndVehicleCapabilities() {
        val build = HeadUnitBuildIdentity(
            manufacturer = "alps",
            brand = "NEUSOFT",
            model = "E01",
            product = "ge13",
            device = "GE13QJ",
            fingerprint = "NEUSOFT/ge13/GE13QJ:5.1/build",
            display = "test-build",
            apiLevel = 22,
        )
        val profile = requireNotNull(ShippedHeadUnitProfiles.profileFor(build))
        assertEquals("geely.e01.ge13.gkui", profile.id.value)
        assertEquals(true, profile.video.hevcEnabledByDefault)
        assertEquals(8, profile.video.carPlayResolutionStep)
        assertEquals(7, profile.video.carLifeResolutionStep)
        assertEquals(30, profile.performance.targetVideoFrameRate)
        assertEquals(VehicleType.ELECTRIC, profile.vehicle?.type)
        assertTrue(profile.capabilities.manufacturer.isEmpty())
        assertTrue(HeadUnitCapability.PLATFORM_VOICE_INPUT_SOURCE in profile.capabilities.model)
        assertEquals(3, profile.audio.media)
        assertEquals(9, profile.audio.assistant.channel)
        assertEquals(6, profile.audio.phone.channel)
        assertTrue(profile.audio.phone.requestFocus)
        assertTrue(profile.audio.assistant.requestFocus)
        assertEquals(10, profile.audio.navigation.channel)
        assertEquals(true, profile.audio.navigation.requestFocus)
        assertTrue(profile.audio.downmixToMono)
        assertTrue(HeadUnitCapability.HUD_NAVIGATION in profile.declaredCapabilities)
        assertTrue(HeadUnitCapability.PLATFORM_MEDIA_INPUT_SOURCE in profile.declaredCapabilities)
        assertTrue(profile.vehicle != null)
        assertTrue(HeadUnitCapability.DAYTIME_RUNNING_LIGHT_CONTROL in profile.declaredCapabilities)
        assertTrue(HeadUnitCapability.OEM_NAVIGATION_MIXING in profile.declaredCapabilities)
        assertNull(ShippedHeadUnitProfiles.profileFor(build.copy(model = "unknown")))
        assertNull(ShippedHeadUnitProfiles.profileFor(build.copy(fingerprint = "unrelated/ge13/GE13QJ:5.1/build")))
    }

    @Test
    fun vf11zgE01BuildMatchesWithoutRequiringTheDeviceCode() {
        val build = HeadUnitBuildIdentity(
            manufacturer = "alps",
            brand = "NEUSOFT",
            model = "E01",
            product = "full_vf11_zg_2wk",
            device = "VF11ZG",
            fingerprint = "NEUSOFT/full_vf11_zg_2wk/vf11_zg_2wk:5.1/LMY47D/1632396283:user/test-keys",
            display = "SW0VF110923H7002.00010",
            apiLevel = 22,
        )
        val profile = requireNotNull(ShippedHeadUnitProfiles.profileFor(build))
        assertEquals("geely.e01.ge13.gkui", profile.id.value)
        assertEquals(profile, ShippedHeadUnitProfiles.profileFor(build.copy(device = "")))
        assertNull(ShippedHeadUnitProfiles.profileFor(build.copy(brand = "unknown")))
    }

    @Test
    fun publicCatalogUsesTheSameProfilesAsExactBuildResolution() {
        val catalog = ShippedHeadUnitProfiles.catalog
        val profile = requireNotNull(ShippedHeadUnitProfiles.profileFor(evidence()))
        assertEquals(profile, catalog.byId(profile.id))
        assertEquals(catalog.variants.size, catalog.variants.map { it.id }.toSet().size)
    }

    private fun evidence(
        manufacturer: String = "BYD",
        brand: String = "BYD",
        model: String = "Tang DM-i",
        product: String = "DiLink5.0",
        fingerprint: String = "BYD-AUTO/IVI/IVI:13/build:user/release-keys",
        display: String = "DiLink 5.0",
    ) = HeadUnitBuildIdentity(
        manufacturer = manufacturer,
        brand = brand,
        model = model,
        product = product,
        device = "IVI",
        fingerprint = fingerprint,
        display = display,
        apiLevel = 33,
    )
}
