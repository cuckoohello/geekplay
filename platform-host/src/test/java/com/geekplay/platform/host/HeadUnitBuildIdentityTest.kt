package com.geekplay.platform.host

import com.geekplay.vehicle.HeadUnitProfileId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitBuildIdentityTest {
    @Test
    fun routeKeyNormalizesBrandAndFingerprintNamespace() {
        val identity = build(
            brand = " NEUSOFT ",
            fingerprint = "Neusoft/product/device:5.1/build",
        )

        assertEquals(
            HeadUnitPlatformRouteKey.require("neusoft", "neusoft"),
            identity.routeKey,
        )
    }

    @Test
    fun incompleteBuildIdentityHasNoVendorRoute() {
        assertNull(build(brand = "", fingerprint = "vendor/product/device").routeKey)
        assertNull(build(brand = "vendor", fingerprint = "").routeKey)
    }

    @Test
    fun exactBuildMatcherRequiresEveryDeclaredFact() {
        val matcher = HeadUnitBuildProfileMatch(
            profileId = HeadUnitProfileId("maker.model.variant"),
            manufacturers = setOf("Maker"),
            brands = setOf("Brand"),
            models = setOf("Model A", "Model B"),
            devices = setOf("device"),
            fingerprintPrefixes = setOf("Brand/product/"),
            displayContains = setOf("Release 5"),
            minApiLevel = 29,
            maxApiLevel = 34,
        )
        val identity = build(
            manufacturer = "maker",
            brand = "brand",
            model = "model b",
            device = "DEVICE",
            fingerprint = "brand/product/device:13/build",
            display = "Vendor Release 5.2",
            apiLevel = 33,
        )

        assertTrue(matcher.matches(identity))
        assertFalse(matcher.matches(identity.copy(device = "other")))
        assertFalse(matcher.matches(identity.copy(apiLevel = 28)))
    }

    @Test
    fun broadOrInvalidBuildMatchersAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitBuildProfileMatch(HeadUnitProfileId("broad"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            HeadUnitBuildProfileMatch(
                profileId = HeadUnitProfileId("invalid-range"),
                models = setOf("model"),
                minApiLevel = 34,
                maxApiLevel = 29,
            )
        }
    }

    private fun build(
        manufacturer: String = "manufacturer",
        brand: String = "brand",
        model: String = "model",
        product: String = "product",
        device: String = "device",
        fingerprint: String = "brand/product/device:1/build",
        display: String = "display",
        apiLevel: Int = 28,
    ) = HeadUnitBuildIdentity(
        manufacturer = manufacturer,
        brand = brand,
        model = model,
        product = product,
        device = device,
        fingerprint = fingerprint,
        display = display,
        apiLevel = apiLevel,
    )
}
