package com.geekplay.configuration

import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.vehicle.HeadUnitProfile

sealed interface ProtocolSettingsDecodeResult<out Value : ProtocolSettingsValue> {
    val value: Value

    data class Current<Value : ProtocolSettingsValue>(
        override val value: Value,
    ) : ProtocolSettingsDecodeResult<Value>

    data class Reset<Value : ProtocolSettingsValue>(
        override val value: Value,
    ) : ProtocolSettingsDecodeResult<Value>
}

/**
 * Protocol-owned current-format codec.
 *
 * The host supplies primitive persistence values and a typed default snapshot. Field names,
 * normalization and reset semantics stay inside the protocol vertical.
 */
interface ProtocolSettingsRegistration<Value : ProtocolSettingsValue> {
    val key: ProtocolSettingsKey<Value>
    val schema: SettingsSchema.ObjectValue

    val protocolId: ProtocolId
        get() = key.protocolId

    /**
     * Compiles this protocol's fresh-install value from product and vehicle facts.
     *
     * The host combines registrations without knowing concrete settings types. Protocol-specific
     * defaults therefore evolve inside the same vertical that owns their key and codec.
     */
    fun freshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): Value

    fun decode(
        values: Map<String, *>,
        defaults: Value,
    ): ProtocolSettingsDecodeResult<Value>

    fun encode(value: Value): Map<String, Any>

    fun decodeInto(
        values: Map<String, *>,
        defaults: ProtocolSettingsSnapshot,
    ): ProtocolSettingsSnapshotDecodeResult {
        return when (val decoded = decode(values, defaults.require(key))) {
            is ProtocolSettingsDecodeResult.Current ->
                ProtocolSettingsSnapshotDecodeResult.Current(defaults.with(key, decoded.value))
            is ProtocolSettingsDecodeResult.Reset ->
                ProtocolSettingsSnapshotDecodeResult.Reset(defaults.with(key, decoded.value))
        }
    }

    fun encodeFrom(settings: ProtocolSettingsSnapshot): Map<String, Any> =
        encode(settings.require(key))

    fun addFreshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
        snapshot: ProtocolSettingsSnapshot,
    ): ProtocolSettingsSnapshot =
        snapshot.with(key, freshInstallDefaults(profile, productIdentity))
}

sealed interface ProtocolSettingsSnapshotDecodeResult {
    val settings: ProtocolSettingsSnapshot

    data class Current(
        override val settings: ProtocolSettingsSnapshot,
    ) : ProtocolSettingsSnapshotDecodeResult

    data class Reset(
        override val settings: ProtocolSettingsSnapshot,
    ) : ProtocolSettingsSnapshotDecodeResult
}
