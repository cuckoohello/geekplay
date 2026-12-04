package com.geekplay.vehicle

import com.geekplay.vehicle.VehicleProfile
import java.util.Collections

/**
 * Explicit inheritance marker. [Override] can carry null, which is different from inheriting.
 */
sealed interface HeadUnitFact<out Value> {
    data object Inherit : HeadUnitFact<Nothing>
    data class Override<Value>(val value: Value) : HeadUnitFact<Value>
}

class HeadUnitProfileFacts(
    val display: HeadUnitFact<HeadUnitDisplayProfile> = HeadUnitFact.Inherit,
    val presentation: HeadUnitFact<HeadUnitPresentationProfile> = HeadUnitFact.Inherit,
    val performance: HeadUnitFact<HeadUnitPerformanceProfile> = HeadUnitFact.Inherit,
    val vehicle: HeadUnitFact<VehicleProfile?> = HeadUnitFact.Inherit,
    capabilities: Set<HeadUnitCapability> = emptySet(),
    val audio: HeadUnitFact<com.geekplay.vehicle.audio.AudioOutputSettings> = HeadUnitFact.Inherit,
    val video: HeadUnitFact<HeadUnitVideoProfile> = HeadUnitFact.Inherit,
    val microphone: HeadUnitFact<HeadUnitMicrophoneProfile> = HeadUnitFact.Inherit,
) {
    val capabilities: Set<HeadUnitCapability> =
        Collections.unmodifiableSet(LinkedHashSet(capabilities))
}

data class HeadUnitManufacturerRegistration(
    val manufacturer: HeadUnitManufacturerId,
    val facts: HeadUnitProfileFacts = HeadUnitProfileFacts(),
)

/**
 * Platform facts in the product hierarchy. A system family is a fact of one platform rather than
 * an additional inheritance parent.
 */
data class HeadUnitPlatformProfileRegistration(
    val manufacturer: HeadUnitManufacturerId,
    val platformArchitecture: HeadUnitPlatformArchitectureId,
    val systemFamily: HeadUnitSystemFamilyId,
    val facts: HeadUnitProfileFacts = HeadUnitProfileFacts(),
)

data class HeadUnitModelProfileRegistration(
    val manufacturer: HeadUnitManufacturerId,
    val platformArchitecture: HeadUnitPlatformArchitectureId,
    val model: HeadUnitModelId,
    val facts: HeadUnitProfileFacts = HeadUnitProfileFacts(),
)

data class HeadUnitVariantRegistration(
    val id: HeadUnitProfileId,
    val identity: HeadUnitIdentity,
    val facts: HeadUnitProfileFacts = HeadUnitProfileFacts(),
)

private data class ProductPlatformKey(
    val manufacturer: HeadUnitManufacturerId,
    val platformArchitecture: HeadUnitPlatformArchitectureId,
)

private data class ProductModelKey(
    val manufacturer: HeadUnitManufacturerId,
    val platformArchitecture: HeadUnitPlatformArchitectureId,
    val model: HeadUnitModelId,
)

/**
 * Indexed manufacturer -> platform -> model -> exact variant profile catalog.
 *
 * Registrations are immutable facts and construction validates the complete parent graph without
 * materializing profiles. Only an exact variant lookup composes and caches a [HeadUnitProfile].
 * Unknown models or variants therefore cannot inherit privileged capabilities accidentally.
 */
class ProductHeadUnitProfileCatalog(
    manufacturers: List<HeadUnitManufacturerRegistration>,
    platforms: List<HeadUnitPlatformProfileRegistration>,
    models: List<HeadUnitModelProfileRegistration>,
    variants: List<HeadUnitVariantRegistration>,
) {
    val manufacturers: List<HeadUnitManufacturerRegistration> =
        Collections.unmodifiableList(ArrayList(manufacturers))
    val platforms: List<HeadUnitPlatformProfileRegistration> =
        Collections.unmodifiableList(ArrayList(platforms))
    val models: List<HeadUnitModelProfileRegistration> =
        Collections.unmodifiableList(ArrayList(models))
    val variants: List<HeadUnitVariantRegistration> =
        Collections.unmodifiableList(ArrayList(variants))

    private val manufacturerById = this.manufacturers.associateBy { it.manufacturer }
    private val platformByKey = this.platforms.associateBy {
        ProductPlatformKey(it.manufacturer, it.platformArchitecture)
    }
    private val modelByKey = this.models.associateBy {
        ProductModelKey(it.manufacturer, it.platformArchitecture, it.model)
    }
    private val variantByIdentity = this.variants.associateBy { it.identity }
    private val variantById = this.variants.associateBy { it.id }
    private val profileCache = mutableMapOf<HeadUnitProfileId, HeadUnitProfile>()

    internal val materializedProfileCount: Int
        @Synchronized get() = profileCache.size

    init {
        require(manufacturerById.size == this.manufacturers.size) {
            "Duplicate head-unit manufacturer registration"
        }
        require(platformByKey.size == this.platforms.size) {
            "Duplicate head-unit platform registration"
        }
        require(modelByKey.size == this.models.size) {
            "Duplicate head-unit model registration"
        }
        require(variantByIdentity.size == this.variants.size) {
            "Ambiguous exact head-unit variant identity"
        }
        require(variantById.size == this.variants.size) {
            "Duplicate head-unit variant profile ID"
        }
        this.platforms.forEach { platform ->
            require(platform.manufacturer in manufacturerById) {
                "Platform has no manufacturer registration: $platform"
            }
        }
        this.models.forEach { model ->
            require(
                ProductPlatformKey(
                    model.manufacturer,
                    model.platformArchitecture,
                ) in platformByKey,
            ) {
                "Model has no platform registration: $model"
            }
        }
        this.variants.forEach { variant ->
            val identity = variant.identity
            val platform = platformByKey[
                ProductPlatformKey(identity.manufacturer, identity.platformArchitecture)
            ]
            require(platform != null) {
                "Variant has no platform registration: ${variant.id.value}"
            }
            require(platform.systemFamily == identity.systemFamily) {
                "Variant system family does not match its platform: ${variant.id.value}"
            }
            require(
                ProductModelKey(
                    identity.manufacturer,
                    identity.platformArchitecture,
                    identity.model,
                ) in modelByKey,
            ) {
                "Variant has no model registration: ${variant.id.value}"
            }
        }
    }

    @Synchronized
    fun byId(id: HeadUnitProfileId): HeadUnitProfile? =
        profileCache[id] ?: variantById[id]?.let { variant ->
            materialize(variant).also { profileCache[id] = it }
        }

    @Synchronized
    fun resolve(identity: HeadUnitIdentity): HeadUnitProfile? =
        variantByIdentity[identity]?.let { variant ->
            profileCache[variant.id] ?: materialize(variant).also {
                profileCache[variant.id] = it
            }
        }

    private fun materialize(variant: HeadUnitVariantRegistration): HeadUnitProfile {
        val identity = variant.identity
        val manufacturer = requireNotNull(manufacturerById[identity.manufacturer])
        val platform = requireNotNull(
            platformByKey[
                ProductPlatformKey(identity.manufacturer, identity.platformArchitecture)
            ],
        )
        val model = requireNotNull(
            modelByKey[
                ProductModelKey(
                    identity.manufacturer,
                    identity.platformArchitecture,
                    identity.model,
                )
            ],
        )
        val layers = listOf(
            manufacturer.facts,
            platform.facts,
            model.facts,
            variant.facts,
        )
        val duplicateCapabilities = layers
            .flatMap { it.capabilities }
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
        require(duplicateCapabilities.isEmpty()) {
            "Capability ownership is ambiguous for ${variant.id.value}: " +
                duplicateCapabilities
        }
        return HeadUnitProfile(
            id = variant.id,
            identity = identity,
            display = layers.resolve(HeadUnitDisplayProfile(), HeadUnitProfileFacts::display),
            presentation = layers.resolve(
                HeadUnitPresentationProfile(),
                HeadUnitProfileFacts::presentation,
            ),
            performance = layers.resolve(
                HeadUnitPerformanceProfile(),
                HeadUnitProfileFacts::performance,
            ),
            capabilities = HeadUnitCapabilityProfile(
                manufacturer = manufacturer.facts.capabilities,
                platform = platform.facts.capabilities,
                model = model.facts.capabilities,
                variant = variant.facts.capabilities,
            ),
            vehicle = layers.resolve(null, HeadUnitProfileFacts::vehicle),
            audio = layers.resolve(com.geekplay.vehicle.audio.AudioOutputSettings(), HeadUnitProfileFacts::audio),
            video = layers.resolve(HeadUnitVideoProfile(), HeadUnitProfileFacts::video),
            microphone = layers.resolve(HeadUnitMicrophoneProfile(), HeadUnitProfileFacts::microphone),
        )
    }
}

private fun <Value> List<HeadUnitProfileFacts>.resolve(
    default: Value,
    selector: (HeadUnitProfileFacts) -> HeadUnitFact<Value>,
): Value {
    var resolved = default
    forEach { facts ->
        when (val fact = selector(facts)) {
            HeadUnitFact.Inherit -> Unit
            is HeadUnitFact.Override -> resolved = fact.value
        }
    }
    return resolved
}
