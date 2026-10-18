package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.ProductIdentity
import com.geekplay.vehicle.HeadUnitProfile

/**
 * Current-format CarPlay settings codec.
 *
 * These keys and their reset semantics belong exclusively to the CarPlay vertical. A missing or
 * different schema resets the whole CarPlay value to current defaults; no alternate field or
 * partial decode path exists.
 */
object CarPlaySettingsCodec {
    const val KEY_SCHEMA_VERSION = "carplay_settings_schema_version"
    const val CURRENT_SCHEMA_VERSION = 1

    private const val KEY_DISPLAY_SCALE_TENTHS = "display_scale_tenths"
    private const val KEY_HEVC_ENABLED = "hevc_enabled"
    private const val KEY_HEVC_SOFTWARE_DECODER_ENABLED = "hevc_software_decoder_enabled"
    private const val KEY_ADVANCED_AUDIO_CHANNEL_MAPPING = "advanced_audio_channel_mapping"
    private const val KEY_AUDIO_PACKET_CAPTURE_ENABLED = "audio_packet_capture_enabled"
    private const val KEY_MICROPHONE_GAIN_PERCENT = "microphone_gain_percent"
    private const val KEY_MANUFACTURER = "manufacturer"
    private const val KEY_MODEL = "model"
    private const val KEY_OEM_LABEL = "oem_label"
    private const val KEY_WIDTH_PHYSICAL_MM = "width_physical_mm"
    private const val KEY_PHYSICAL_SIZE_BASIS = "physical_size_basis"
    private const val KEY_DOCK = "dock"
    private const val KEY_RIGHT_HAND_DRIVE = "right_hand_drive"
    private const val KEY_SAFE_AREA_DRAW_OUTSIDE = "safe_area_draw_outside"
    private const val KEY_LOCATION_REPORTING_ENABLED = "location_reporting_enabled"

    fun decode(
        values: Map<String, *>,
        defaults: CarPlaySettings = CarPlaySettings(),
    ): ProtocolSettingsDecodeResult<CarPlaySettings> {
        val normalizedDefaults = defaults.normalized()
        if (values.int(KEY_SCHEMA_VERSION, 0) != CURRENT_SCHEMA_VERSION) {
            return ProtocolSettingsDecodeResult.Reset(normalizedDefaults)
        }
        return ProtocolSettingsDecodeResult.Current(
            CarPlaySettings(
                displayScaleTenths =
                    values.int(
                        KEY_DISPLAY_SCALE_TENTHS,
                        normalizedDefaults.displayScaleTenths,
                    ),
                hevcEnabled = values.boolean(KEY_HEVC_ENABLED, normalizedDefaults.hevcEnabled),
                hevcSoftwareDecoderEnabled =
                    values.boolean(
                        KEY_HEVC_SOFTWARE_DECODER_ENABLED,
                        normalizedDefaults.hevcSoftwareDecoderEnabled,
                    ),
                advancedAudioChannelMapping =
                    values.boolean(
                        KEY_ADVANCED_AUDIO_CHANNEL_MAPPING,
                        normalizedDefaults.advancedAudioChannelMapping,
                    ),
                audioPacketCaptureEnabled =
                    values.boolean(
                        KEY_AUDIO_PACKET_CAPTURE_ENABLED,
                        normalizedDefaults.audioPacketCaptureEnabled,
                    ),
                microphoneGainPercent =
                    values.int(
                        KEY_MICROPHONE_GAIN_PERCENT,
                        normalizedDefaults.microphoneGainPercent,
                    ),
                manufacturer = values.string(KEY_MANUFACTURER, normalizedDefaults.manufacturer),
                model = values.string(KEY_MODEL, normalizedDefaults.model),
                oemLabel = values.string(KEY_OEM_LABEL, normalizedDefaults.oemLabel),
                widthPhysicalMm =
                    values.int(KEY_WIDTH_PHYSICAL_MM, normalizedDefaults.widthPhysicalMm),
                physicalSizeBasis =
                    values.enum(KEY_PHYSICAL_SIZE_BASIS, normalizedDefaults.physicalSizeBasis),
                dock = values.enum(KEY_DOCK, normalizedDefaults.dock),
                rightHandDrive =
                    values.boolean(KEY_RIGHT_HAND_DRIVE, normalizedDefaults.rightHandDrive),
                safeAreaDrawOutside =
                    values.boolean(
                        KEY_SAFE_AREA_DRAW_OUTSIDE,
                        normalizedDefaults.safeAreaDrawOutside,
                    ),
                locationReportingEnabled =
                    values.boolean(
                        KEY_LOCATION_REPORTING_ENABLED,
                        normalizedDefaults.locationReportingEnabled,
                    ),
            ).normalized(),
        )
    }

    fun encode(settings: CarPlaySettings): Map<String, Any> {
        val normalized = settings.normalized()
        return linkedMapOf(
            KEY_SCHEMA_VERSION to CURRENT_SCHEMA_VERSION,
            KEY_DISPLAY_SCALE_TENTHS to normalized.displayScaleTenths,
            KEY_HEVC_ENABLED to normalized.hevcEnabled,
            KEY_HEVC_SOFTWARE_DECODER_ENABLED to normalized.hevcSoftwareDecoderEnabled,
            KEY_ADVANCED_AUDIO_CHANNEL_MAPPING to normalized.advancedAudioChannelMapping,
            KEY_AUDIO_PACKET_CAPTURE_ENABLED to normalized.audioPacketCaptureEnabled,
            KEY_MICROPHONE_GAIN_PERCENT to normalized.microphoneGainPercent,
            KEY_MANUFACTURER to normalized.manufacturer,
            KEY_MODEL to normalized.model,
            KEY_OEM_LABEL to normalized.oemLabel,
            KEY_WIDTH_PHYSICAL_MM to normalized.widthPhysicalMm,
            KEY_PHYSICAL_SIZE_BASIS to normalized.physicalSizeBasis.name,
            KEY_DOCK to normalized.dock.name,
            KEY_RIGHT_HAND_DRIVE to normalized.rightHandDrive,
            KEY_SAFE_AREA_DRAW_OUTSIDE to normalized.safeAreaDrawOutside,
            KEY_LOCATION_REPORTING_ENABLED to normalized.locationReportingEnabled,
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

    override fun freshInstallDefaults(
        profile: HeadUnitProfile,
        productIdentity: ProductIdentity,
    ): CarPlaySettings =
        CarPlaySettings(
            manufacturer = productIdentity.displayName,
            model = productIdentity.displayName,
            oemLabel =
                profile.presentation.defaultVehicleName
                    ?: productIdentity.displayName,
        ).normalized()

    override fun decode(
        values: Map<String, *>,
        defaults: CarPlaySettings,
    ): ProtocolSettingsDecodeResult<CarPlaySettings> =
        CarPlaySettingsCodec.decode(values, defaults)

    override fun encode(value: CarPlaySettings): Map<String, Any> =
        CarPlaySettingsCodec.encode(value)
}
