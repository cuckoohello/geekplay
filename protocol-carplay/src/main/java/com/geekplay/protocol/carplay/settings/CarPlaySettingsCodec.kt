package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.SettingsSchema
import com.geekplay.configuration.settingsEnum
import com.geekplay.configuration.ProductIdentity
import com.geekplay.vehicle.HeadUnitProfile

/**
 * CarPlay field definitions use the product-wide JSON Schema and compatibility rules.
 */
object CarPlaySettingsCodec {

    /** Legacy key name kept so existing installs retain their saved step. */
    private const val KEY_DISPLAY_SCALE_STEP = "display_scale_tenths"
    private const val KEY_TARGET_VIDEO_FRAME_RATE = "target_video_frame_rate"
    private const val KEY_HEVC_ENABLED = "hevc_enabled"
    private const val KEY_HEVC_SOFTWARE_DECODER_ENABLED = "hevc_software_decoder_enabled"
    private const val KEY_ADVANCED_AUDIO_CHANNEL_MAPPING = "advanced_audio_channel_mapping"
    private const val KEY_CAR_BLUETOOTH_AUDIO_ENABLED = "car_bluetooth_audio_enabled"
    private const val KEY_AUDIO_PACKET_CAPTURE_ENABLED = "audio_packet_capture_enabled"
    private const val KEY_OEM_LABEL = "oem_label"
    private const val KEY_DOCK = "dock"
    private const val KEY_RIGHT_HAND_DRIVE = "right_hand_drive"

    val schema = SettingsSchema.ObjectValue(mapOf(
        KEY_DISPLAY_SCALE_STEP to SettingsSchema.IntegerValue(3, 10),
        KEY_TARGET_VIDEO_FRAME_RATE to SettingsSchema.IntegerValue(
            CarPlaySettings.MIN_TARGET_VIDEO_FRAME_RATE,
            CarPlaySettings.MAX_TARGET_VIDEO_FRAME_RATE,
            CarPlaySettings.TARGET_VIDEO_FRAME_RATE_STEP,
        ),
        KEY_HEVC_ENABLED to SettingsSchema.BooleanValue,
        KEY_HEVC_SOFTWARE_DECODER_ENABLED to SettingsSchema.BooleanValue,
        KEY_ADVANCED_AUDIO_CHANNEL_MAPPING to SettingsSchema.BooleanValue,
        KEY_CAR_BLUETOOTH_AUDIO_ENABLED to SettingsSchema.BooleanValue,
        KEY_AUDIO_PACKET_CAPTURE_ENABLED to SettingsSchema.BooleanValue,
        KEY_OEM_LABEL to SettingsSchema.StringValue(),
        KEY_DOCK to settingsEnum<CarPlayDock>(),
        KEY_RIGHT_HAND_DRIVE to SettingsSchema.BooleanValue,
    ))

    fun decode(
        values: Map<String, *>,
        defaults: CarPlaySettings = CarPlaySettings(),
    ): ProtocolSettingsDecodeResult<CarPlaySettings> {
        val normalizedDefaults = defaults.normalized()
        val compatible = schema.compatibleValues(values)
        return ProtocolSettingsDecodeResult.Current(
            CarPlaySettings(
                displayScaleStep =
                    compatible.int(
                        KEY_DISPLAY_SCALE_STEP,
                        normalizedDefaults.displayScaleStep,
                    ),
                targetVideoFrameRate =
                    compatible.int(
                        KEY_TARGET_VIDEO_FRAME_RATE,
                        normalizedDefaults.targetVideoFrameRate,
                    ),
                hevcEnabled = compatible.boolean(KEY_HEVC_ENABLED, normalizedDefaults.hevcEnabled),
                hevcSoftwareDecoderEnabled =
                    compatible.boolean(
                        KEY_HEVC_SOFTWARE_DECODER_ENABLED,
                        normalizedDefaults.hevcSoftwareDecoderEnabled,
                    ),
                advancedAudioChannelMapping =
                    compatible.boolean(
                        KEY_ADVANCED_AUDIO_CHANNEL_MAPPING,
                        normalizedDefaults.advancedAudioChannelMapping,
                    ),
                audioPacketCaptureEnabled =
                    compatible.boolean(
                        KEY_AUDIO_PACKET_CAPTURE_ENABLED,
                        normalizedDefaults.audioPacketCaptureEnabled,
                    ),
                carBluetoothAudioEnabled = compatible.boolean(
                    KEY_CAR_BLUETOOTH_AUDIO_ENABLED,
                    normalizedDefaults.carBluetoothAudioEnabled,
                ),
                oemLabel = compatible.string(KEY_OEM_LABEL, normalizedDefaults.oemLabel),
                dock = compatible.enum(KEY_DOCK, normalizedDefaults.dock),
                rightHandDrive =
                    compatible.boolean(KEY_RIGHT_HAND_DRIVE, normalizedDefaults.rightHandDrive),
            ).normalized(),
        )
    }

    fun encode(settings: CarPlaySettings): Map<String, Any> {
        val normalized = settings.normalized()
        return linkedMapOf(
            KEY_DISPLAY_SCALE_STEP to normalized.displayScaleStep,
            KEY_TARGET_VIDEO_FRAME_RATE to normalized.targetVideoFrameRate,
            KEY_HEVC_ENABLED to normalized.hevcEnabled,
            KEY_HEVC_SOFTWARE_DECODER_ENABLED to normalized.hevcSoftwareDecoderEnabled,
            KEY_ADVANCED_AUDIO_CHANNEL_MAPPING to normalized.advancedAudioChannelMapping,
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to normalized.carBluetoothAudioEnabled,
            KEY_AUDIO_PACKET_CAPTURE_ENABLED to normalized.audioPacketCaptureEnabled,
            KEY_OEM_LABEL to normalized.oemLabel,
            KEY_DOCK to normalized.dock.name,
            KEY_RIGHT_HAND_DRIVE to normalized.rightHandDrive,
        )
    }

    private fun Map<String, *>.boolean(key: String, default: Boolean): Boolean =
        this[key] as? Boolean ?: default

    private fun Map<String, *>.int(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, *>.string(key: String, default: String): String =
        this[key] as? String ?: default

    private inline fun <reified Value : Enum<Value>> Map<String, *>.enum(
        key: String,
        default: Value,
    ): Value {
        val stored = this[key] as? String ?: return default
        return enumValues<Value>().firstOrNull { it.name == stored } ?: default
    }
}

object CarPlaySettingsRegistration : ProtocolSettingsRegistration<CarPlaySettings> {
    override val key = CarPlaySettings.KEY
    override val schema = CarPlaySettingsCodec.schema

    override fun freshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): CarPlaySettings {
        val defaults = CarPlaySettings(
            displayScaleStep =
                profile.video.carPlayResolutionStep ?: CarPlaySettings.DEFAULT_DISPLAY_SCALE_STEP,
            targetVideoFrameRate = profile.performance.targetVideoFrameRate,
            oemLabel =
                profile.presentation.defaultVehicleName
                    ?: productIdentity.displayName,
        )
        return defaults.copy(
            hevcEnabled = profile.video.hevcEnabledByDefault ?: defaults.hevcEnabled,
        ).normalized()
    }

    override fun decode(
        values: Map<String, *>,
        defaults: CarPlaySettings,
    ): ProtocolSettingsDecodeResult<CarPlaySettings> =
        CarPlaySettingsCodec.decode(values, defaults)

    override fun encode(value: CarPlaySettings): Map<String, Any> =
        CarPlaySettingsCodec.encode(value)
}
