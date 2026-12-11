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
    /** Legacy key name kept so existing installs retain their saved step. */
    private const val KEY_VIDEO_SCALE_STEP = "video_scale_tenths"
    private const val KEY_TARGET_VIDEO_FRAME_RATE = "target_video_frame_rate"

    val schema = SettingsSchema.ObjectValue(
        mapOf(
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to SettingsSchema.BooleanValue,
            KEY_VIDEO_SCALE_STEP to SettingsSchema.IntegerValue(3, 10),
            KEY_TARGET_VIDEO_FRAME_RATE to SettingsSchema.IntegerValue(
                CarLifeSettings.MIN_TARGET_VIDEO_FRAME_RATE,
                CarLifeSettings.MAX_TARGET_VIDEO_FRAME_RATE,
                CarLifeSettings.TARGET_VIDEO_FRAME_RATE_STEP,
            ),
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
                videoScaleStep = compatible.int(
                    KEY_VIDEO_SCALE_STEP,
                    normalizedDefaults.videoScaleStep,
                ),
                targetVideoFrameRate = compatible.int(
                    KEY_TARGET_VIDEO_FRAME_RATE,
                    normalizedDefaults.targetVideoFrameRate,
                ),
            ).normalized(),
        )
    }

    fun encode(settings: CarLifeSettings): Map<String, Any> {
        val normalized = settings.normalized()
        return linkedMapOf(
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to normalized.carBluetoothAudioEnabled,
            KEY_VIDEO_SCALE_STEP to normalized.videoScaleStep,
            KEY_TARGET_VIDEO_FRAME_RATE to normalized.targetVideoFrameRate,
        )
    }

    private fun Map<String, *>.boolean(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default

    private fun Map<String, *>.int(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default
}

object CarLifeSettingsRegistration : ProtocolSettingsRegistration<CarLifeSettings> {
    override val key = CarLifeSettings.KEY
    override val schema = CarLifeSettingsCodec.schema

    override fun freshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): CarLifeSettings = CarLifeSettings(
        videoScaleStep =
            profile.video.carLifeResolutionStep ?: CarLifeSettings.DEFAULT_VIDEO_SCALE_STEP,
        targetVideoFrameRate = profile.performance.targetVideoFrameRate,
    )

    override fun decode(
        values: Map<String, *>,
        defaults: CarLifeSettings,
    ): ProtocolSettingsDecodeResult<CarLifeSettings> =
        CarLifeSettingsCodec.decode(values, defaults)

    override fun encode(value: CarLifeSettings): Map<String, Any> =
        CarLifeSettingsCodec.encode(value)
}
