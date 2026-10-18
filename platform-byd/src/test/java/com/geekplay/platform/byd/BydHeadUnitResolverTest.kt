package com.geekplay.platform.byd

import com.geekplay.platform.host.HeadUnitBuildIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BydHeadUnitResolverTest {
    @Test
    fun exactBydTangDiLink5ImageSelectsMainScreenOnlyProfile() {
        val resolved = requireNotNull(
            BydHeadUnitResolver.resolve(
                evidence(),
            ),
        )

        assertEquals(BydHeadUnitProfiles.TANG_2024_DILINK_5, resolved.profile)
        assertEquals(2_560, resolved.profile.display.referenceSize?.widthPixels)
        assertEquals(1_440, resolved.profile.display.referenceSize?.heightPixels)
        assertEquals(30, resolved.profile.performance.targetVideoFrameRate)
        assertEquals(100, resolved.profile.performance.mainMediaAudioBufferDurationMs)
        assertTrue(resolved.profile.declaredCapabilities.isEmpty())
    }

    @Test
    fun modelNameWithoutTrustedBydFirmwareIsRejected() {
        assertNull(
            BydHeadUnitResolver.resolve(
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
        assertNull(BydHeadUnitResolver.resolve(evidence(model = "HAN")))
        assertNull(
            BydHeadUnitResolver.resolve(
                evidence(
                    product = "DiLink3.0",
                    fingerprint = "BYD-AUTO/DiLink3.0/device:10/build",
                    display = "DiLink 3.0",
                ),
            ),
        )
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
