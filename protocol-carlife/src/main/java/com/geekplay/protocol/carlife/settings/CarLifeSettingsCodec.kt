package com.geekplay.protocol.carlife.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.SettingsSchema
import com.geekplay.vehicle.HeadUnitProfile

/**
 * CarLife settings use the product-wide JSON Schema and compatibility rules.
 */
object CarLifeSettingsCodec {
    private const val KEY_CAR_BLUETOOTH_AUDIO_ENABLED = "car_bluetooth_audio_enabled"

    val schema = SettingsSchema.ObjectValue(
        mapOf(
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to SettingsSchema.BooleanValue,
        ),
    )

    fun decode(
        values: Map<String, *>,
        defaults: CarLifeSettings = CarLifeSettings(),
    ): ProtocolSettingsDecodeResult<CarLifeSettings> {
        val normalizedDefaults = defaults.normalized()
        val compatible = schema.compatibleValues(values)
        return ProtocolSettingsDecodeResult.Current(
            CarLifeSettings(
                carBluetoothAudioEnabled = compatible.boolean(
                    KEY_CAR_BLUETOOTH_AUDIO_ENABLED,
                    normalizedDefaults.carBluetoothAudioEnabled,
                ),
            ).normalized(),
        )
    }

    fun encode(settings: CarLifeSettings): Map<String, Any> {
        val normalized = settings.normalized()
        return linkedMapOf(
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to normalized.carBluetoothAudioEnabled,
        )
    }

    private fun Map<String, *>.boolean(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default
}

object CarLifeSettingsRegistration : ProtocolSettingsRegistration<CarLifeSettings> {
    override val key = CarLifeSettings.KEY
    override val schema = CarLifeSettingsCodec.schema

    override fun freshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): CarLifeSettings = CarLifeSettings()

    override fun decode(
        values: Map<String, *>,
        defaults: CarLifeSettings,
    ): ProtocolSettingsDecodeResult<CarLifeSettings> =
        CarLifeSettingsCodec.decode(values, defaults)

    override fun encode(value: CarLifeSettings): Map<String, Any> =
        CarLifeSettingsCodec.encode(value)
}
