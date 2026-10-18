package com.geekplay.projection

import java.util.Collections

/** A method is explicitly supported by its integration, never inferred from a transport enum. */
data class ConnectionMethodDescriptor(
    val id: ConnectionMethodId,
    val kind: ConnectionMethodKind,
    val initiation: ConnectionInitiation,
) {
    init {
        require(
            (kind == ConnectionMethodKind.USB) ==
                (initiation == ConnectionInitiation.USB_ATTACH),
        ) {
            "USB connection methods must use USB_ATTACH and wireless methods must not"
        }
    }
}

enum class ConnectionMethodKind {
    USB,
    WIRELESS,
}

class ProtocolDescriptor(
    val id: ProtocolId,
    methods: List<ConnectionMethodDescriptor>,
) {
    val methods: List<ConnectionMethodDescriptor> =
        Collections.unmodifiableList(ArrayList(methods))

    init {
        require(this.methods.isNotEmpty()) { "Protocol ${id.value} has no connection methods" }
        require(this.methods.map { it.id }.distinct().size == this.methods.size) {
            "Duplicate connection method in protocol ${id.value}"
        }
    }
}

/**
 * Explicit build-time catalog. This contains descriptions, not loaded classes or runtime services.
 * Registration order is presentation order; duplicate identities are errors, not priority rules.
 */
class ProtocolCatalog(protocols: List<ProtocolDescriptor>) {
    val protocols: List<ProtocolDescriptor> =
        Collections.unmodifiableList(ArrayList(protocols))
    private val methods = linkedMapOf<ConnectionMethodKey, ConnectionMethodDescriptor>()

    init {
        require(this.protocols.map { it.id }.distinct().size == this.protocols.size) {
            "Duplicate protocol registration"
        }
        this.protocols.forEach { protocol ->
            protocol.methods.forEach { method ->
                methods[ConnectionMethodKey(protocol.id, method.id)] = method
            }
        }
    }

    fun method(key: ConnectionMethodKey): ConnectionMethodDescriptor? = methods[key]

    /** Runtime evidence decides availability; registration alone never proves readiness. */
    fun offer(
        key: ConnectionMethodKey,
        availability: ConnectionAvailability,
        targets: Set<ConnectionTargetId> = emptySet(),
    ): ConnectionOffer {
        val method = requireNotNull(methods[key]) { "Unregistered connection method: $key" }
        return ConnectionOffer(key, method.initiation, availability, targets)
    }
}

/** Marker for one protocol vertical's immutable, strongly typed settings value. */
interface ProtocolSettingsValue

data class ProtocolSettingsChange<Value : ProtocolSettingsValue>(
    val key: ProtocolSettingsKey<Value>,
    val value: Value,
) {
    init {
        require(key.valueClass.isInstance(value)) {
            "Settings value for ${key.protocolId.value} must be ${key.valueClass.name}"
        }
    }
}

/**
 * Type token for the one settings value owned by a protocol vertical.
 *
 * The host can carry settings without knowing their fields, while a protocol can only retrieve a
 * value through the key declaring its exact runtime type. One protocol has at most one key.
 */
data class ProtocolSettingsKey<Value : ProtocolSettingsValue>(
    val protocolId: ProtocolId,
    val valueClass: Class<Value>,
)

/**
 * Immutable, type-checked collection of protocol-owned settings.
 *
 * This is deliberately not a string document or a persistence format. Codecs and stores remain in
 * the owning protocol vertical; the snapshot only lets the product-wide Save/Cancel transaction
 * remain atomic across independently typed settings.
 */
class ProtocolSettingsSnapshot(
    values: Map<ProtocolSettingsKey<*>, ProtocolSettingsValue> = emptyMap(),
) {
    private val values: Map<ProtocolSettingsKey<*>, ProtocolSettingsValue> =
        Collections.unmodifiableMap(LinkedHashMap(values))

    init {
        require(this.values.keys.map { it.protocolId }.distinct().size == this.values.size) {
            "A protocol can own only one settings value"
        }
        this.values.forEach { (key, value) ->
            require(key.valueClass.isInstance(value)) {
                "Settings value for ${key.protocolId.value} must be ${key.valueClass.name}"
            }
        }
    }

    operator fun <Value : ProtocolSettingsValue> get(
        key: ProtocolSettingsKey<Value>,
    ): Value? = values[key]?.let(key.valueClass::cast)

    fun <Value : ProtocolSettingsValue> require(
        key: ProtocolSettingsKey<Value>,
    ): Value = requireNotNull(get(key)) {
        "No settings registered for ${key.protocolId.value}"
    }

    fun <Value : ProtocolSettingsValue> with(
        key: ProtocolSettingsKey<Value>,
        value: Value,
    ): ProtocolSettingsSnapshot {
        require(key.valueClass.isInstance(value)) {
            "Settings value for ${key.protocolId.value} must be ${key.valueClass.name}"
        }
        return ProtocolSettingsSnapshot(
            values.filterKeys { it.protocolId != key.protocolId } + (key to value),
        )
    }

    fun applying(change: ProtocolSettingsChange<*>): ProtocolSettingsSnapshot =
        change.applyTo(this)

    fun changedProtocolIds(other: ProtocolSettingsSnapshot): Set<ProtocolId> {
        val protocols =
            values.keys.mapTo(linkedSetOf()) { it.protocolId } +
                other.values.keys.map { it.protocolId }
        return protocols.filterTo(linkedSetOf()) { protocolId ->
            values.entries.firstOrNull { it.key.protocolId == protocolId } !=
                other.values.entries.firstOrNull { it.key.protocolId == protocolId }
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ProtocolSettingsSnapshot && values == other.values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = "ProtocolSettingsSnapshot(protocols=${values.size})"

    companion object {
        val EMPTY = ProtocolSettingsSnapshot()
    }
}

private fun <Value : ProtocolSettingsValue> ProtocolSettingsChange<Value>.applyTo(
    snapshot: ProtocolSettingsSnapshot,
): ProtocolSettingsSnapshot = snapshot.with(key, value)
