package com.geekplay.platform.host

import android.os.Build
import com.geekplay.vehicle.HeadUnitProfileId
import java.util.Locale

/**
 * Immutable Android build facts captured once before platform routing.
 *
 * These raw facts are routing input, not the normalized vehicle-domain [HeadUnitIdentity].
 */
data class HeadUnitBuildIdentity(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val product: String,
    val device: String,
    val fingerprint: String,
    val display: String,
    val apiLevel: Int,
) {
    val fingerprintNamespace: String
        get() = fingerprint.substringBefore('/').normalizeRoutePart()

    val routeKey: HeadUnitPlatformRouteKey?
        get() = HeadUnitPlatformRouteKey.create(
            brand = brand,
            fingerprintNamespace = fingerprintNamespace,
        )

    companion object {
        fun read(): HeadUnitBuildIdentity =
            HeadUnitBuildIdentity(
                manufacturer = Build.MANUFACTURER.orEmpty(),
                brand = Build.BRAND.orEmpty(),
                model = Build.MODEL.orEmpty(),
                product = Build.PRODUCT.orEmpty(),
                device = Build.DEVICE.orEmpty(),
                fingerprint = Build.FINGERPRINT.orEmpty(),
                display = Build.DISPLAY.orEmpty(),
                apiLevel = Build.VERSION.SDK_INT,
            )
    }
}

/**
 * Declarative Android build facts for one exact vehicle profile.
 *
 * A generated profile catalog uses this matcher only after the coarse platform route has selected
 * its vendor module. Vendor-private capabilities still require that module's independent trusted
 * runtime evidence before they can be enabled.
 */
data class HeadUnitBuildProfileMatch(
    val profileId: HeadUnitProfileId,
    val manufacturers: Set<String> = emptySet(),
    val brands: Set<String> = emptySet(),
    val models: Set<String> = emptySet(),
    val products: Set<String> = emptySet(),
    val devices: Set<String> = emptySet(),
    val fingerprintPrefixes: Set<String> = emptySet(),
    val displayContains: Set<String> = emptySet(),
    val minApiLevel: Int? = null,
    val maxApiLevel: Int? = null,
) {
    init {
        val stringSets = listOf(
            manufacturers,
            brands,
            models,
            products,
            devices,
            fingerprintPrefixes,
            displayContains,
        )
        require(stringSets.flatten().all { it.isNotBlank() && it == it.trim() }) {
            "Head-unit build match values must be non-blank and trimmed"
        }
        require(models.isNotEmpty() || devices.isNotEmpty() || fingerprintPrefixes.isNotEmpty()) {
            "A head-unit build match requires a model, device or fingerprint prefix"
        }
        require(minApiLevel == null || minApiLevel > 0)
        require(maxApiLevel == null || maxApiLevel > 0)
        require(minApiLevel == null || maxApiLevel == null || minApiLevel <= maxApiLevel)
    }

    fun matches(identity: HeadUnitBuildIdentity): Boolean =
        manufacturers.matchesExact(identity.manufacturer) &&
            brands.matchesExact(identity.brand) &&
            models.matchesExact(identity.model) &&
            products.matchesExact(identity.product) &&
            devices.matchesExact(identity.device) &&
            fingerprintPrefixes.matchesPrefix(identity.fingerprint) &&
            displayContains.matchesContains(identity.display) &&
            (minApiLevel == null || identity.apiLevel >= minApiLevel) &&
            (maxApiLevel == null || identity.apiLevel <= maxApiLevel)

    private fun Set<String>.matchesExact(actual: String): Boolean =
        isEmpty() || any { expected -> actual.equals(expected, ignoreCase = true) }

    private fun Set<String>.matchesPrefix(actual: String): Boolean =
        isEmpty() || any { prefix -> actual.startsWith(prefix, ignoreCase = true) }

    private fun Set<String>.matchesContains(actual: String): Boolean =
        isEmpty() || any { part -> actual.contains(part, ignoreCase = true) }
}

/**
 * Stable, low-cost platform-family routing key.
 *
 * Brand and fingerprint namespace are both required so a generic hardware manufacturer string
 * cannot route a build into a vendor-private platform implementation.
 */
class HeadUnitPlatformRouteKey private constructor(
    val brand: String,
    val fingerprintNamespace: String,
) {
    override fun equals(other: Any?): Boolean =
        other is HeadUnitPlatformRouteKey &&
            brand == other.brand &&
            fingerprintNamespace == other.fingerprintNamespace

    override fun hashCode(): Int =
        31 * brand.hashCode() + fingerprintNamespace.hashCode()

    override fun toString(): String = "$brand/$fingerprintNamespace"

    companion object {
        fun create(
            brand: String,
            fingerprintNamespace: String,
        ): HeadUnitPlatformRouteKey? {
            val normalizedBrand = brand.normalizeRoutePart()
            val normalizedNamespace = fingerprintNamespace.normalizeRoutePart()
            if (normalizedBrand.isEmpty() || normalizedNamespace.isEmpty()) return null
            return HeadUnitPlatformRouteKey(
                brand = normalizedBrand,
                fingerprintNamespace = normalizedNamespace,
            )
        }

        fun require(
            brand: String,
            fingerprintNamespace: String,
        ): HeadUnitPlatformRouteKey =
            requireNotNull(create(brand, fingerprintNamespace)) {
                "Head-unit platform route key parts must be non-blank"
            }
    }
}

private fun String.normalizeRoutePart(): String =
    trim().lowercase(Locale.ROOT)
