package com.geekplay.protocol.carplay.settings

import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.SettingsSchema
import com.geekplay.configuration.settingsEnum
import com.geekplay.configuration.ProductIdentity
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize

/**
 * CarPlay field definitions use the product-wide JSON Schema and compatibility rules.
 */
object CarPlaySettingsCodec {

    private const val KEY_DISPLAY_SCALE_TENTHS = "display_scale_tenths"
    private const val KEY_HEVC_ENABLED = "hevc_enabled"
    private const val KEY_HEVC_SOFTWARE_DECODER_ENABLED = "hevc_software_decoder_enabled"
    private const val KEY_ADVANCED_AUDIO_CHANNEL_MAPPING = "advanced_audio_channel_mapping"
    private const val KEY_CAR_BLUETOOTH_AUDIO_ENABLED = "car_bluetooth_audio_enabled"
    private const val KEY_AUDIO_PACKET_CAPTURE_ENABLED = "audio_packet_capture_enabled"
    private const val KEY_WIRELESS_MICROPHONE_ENCODING = "wireless_microphone_encoding"
    private const val KEY_MANUFACTURER = "manufacturer"
    private const val KEY_MODEL = "model"
    private const val KEY_OEM_LABEL = "oem_label"
    private const val KEY_WIDTH_PHYSICAL_MM = "width_physical_mm"
    private const val KEY_PHYSICAL_SIZE_BASIS = "physical_size_basis"
    private const val KEY_DOCK = "dock"
    private const val KEY_RIGHT_HAND_DRIVE = "right_hand_drive"
    private const val KEY_SAFE_AREA_DRAW_OUTSIDE = "safe_area_draw_outside"
    const val SAFE_AREAS_KEY = "safe_areas"

    val schema = SettingsSchema.ObjectValue(mapOf(
        KEY_DISPLAY_SCALE_TENTHS to SettingsSchema.IntegerValue(3, 10),
        KEY_HEVC_ENABLED to SettingsSchema.BooleanValue,
        KEY_HEVC_SOFTWARE_DECODER_ENABLED to SettingsSchema.BooleanValue,
        KEY_ADVANCED_AUDIO_CHANNEL_MAPPING to SettingsSchema.BooleanValue,
        KEY_CAR_BLUETOOTH_AUDIO_ENABLED to SettingsSchema.BooleanValue,
        KEY_AUDIO_PACKET_CAPTURE_ENABLED to SettingsSchema.BooleanValue,
        KEY_WIRELESS_MICROPHONE_ENCODING to settingsEnum<WirelessMicrophoneEncoding>(),
        KEY_MANUFACTURER to SettingsSchema.StringValue(),
        KEY_MODEL to SettingsSchema.StringValue(),
        KEY_OEM_LABEL to SettingsSchema.StringValue(),
        KEY_WIDTH_PHYSICAL_MM to SettingsSchema.IntegerValue(100, 400, 50),
        KEY_PHYSICAL_SIZE_BASIS to settingsEnum<PhysicalSizeBasis>(),
        KEY_DOCK to settingsEnum<CarPlayDock>(),
        KEY_RIGHT_HAND_DRIVE to SettingsSchema.BooleanValue,
        KEY_SAFE_AREA_DRAW_OUTSIDE to SettingsSchema.BooleanValue,
        SAFE_AREAS_KEY to SettingsSchema.ObjectValue(emptyMap(), mapOf(
            "^[1-9][0-9]{0,4}x[1-9][0-9]{0,4}$" to SettingsSchema.ObjectValue(
                listOf("left", "top", "right", "bottom").associateWith { SettingsSchema.IntegerValue(0, 99_999) },
            ),
        )),
    ))

    fun decode(
        values: Map<String, *>,
        defaults: CarPlaySettings = CarPlaySettings(),
    ): ProtocolSettingsDecodeResult<CarPlaySettings> {
        val normalizedDefaults = defaults.normalized()
        val compatible = schema.compatibleValues(values)
        return ProtocolSettingsDecodeResult.Current(
            CarPlaySettings(
                displayScaleTenths =
                    compatible.int(
                        KEY_DISPLAY_SCALE_TENTHS,
                        normalizedDefaults.displayScaleTenths,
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
                wirelessMicrophoneEncoding = compatible.enum(
                    KEY_WIRELESS_MICROPHONE_ENCODING,
                    normalizedDefaults.wirelessMicrophoneEncoding,
                ),
                carBluetoothAudioEnabled = compatible.boolean(
                    KEY_CAR_BLUETOOTH_AUDIO_ENABLED,
                    normalizedDefaults.carBluetoothAudioEnabled,
                ),
                manufacturer = compatible.string(KEY_MANUFACTURER, normalizedDefaults.manufacturer),
                model = compatible.string(KEY_MODEL, normalizedDefaults.model),
                oemLabel = compatible.string(KEY_OEM_LABEL, normalizedDefaults.oemLabel),
                widthPhysicalMm =
                    compatible.int(KEY_WIDTH_PHYSICAL_MM, normalizedDefaults.widthPhysicalMm),
                physicalSizeBasis =
                    compatible.enum(KEY_PHYSICAL_SIZE_BASIS, normalizedDefaults.physicalSizeBasis),
                dock = compatible.enum(KEY_DOCK, normalizedDefaults.dock),
                rightHandDrive =
                    compatible.boolean(KEY_RIGHT_HAND_DRIVE, normalizedDefaults.rightHandDrive),
                safeAreaDrawOutside =
                    compatible.boolean(
                        KEY_SAFE_AREA_DRAW_OUTSIDE,
                        normalizedDefaults.safeAreaDrawOutside,
                    ),
                safeAreas = (compatible[SAFE_AREAS_KEY] as? Map<*, *>)?.entries?.mapNotNull { (key, value) ->
                    decodeSafeArea(key as? String ?: return@mapNotNull null, value as? Map<*, *> ?: return@mapNotNull null)
                }?.toMap() ?: defaults.safeAreas,
            ).normalized(),
        )
    }

    fun encode(settings: CarPlaySettings): Map<String, Any> {
        val normalized = settings.normalized()
        return linkedMapOf(
            KEY_DISPLAY_SCALE_TENTHS to normalized.displayScaleTenths,
            KEY_HEVC_ENABLED to normalized.hevcEnabled,
            KEY_HEVC_SOFTWARE_DECODER_ENABLED to normalized.hevcSoftwareDecoderEnabled,
            KEY_ADVANCED_AUDIO_CHANNEL_MAPPING to normalized.advancedAudioChannelMapping,
            KEY_CAR_BLUETOOTH_AUDIO_ENABLED to normalized.carBluetoothAudioEnabled,
            KEY_AUDIO_PACKET_CAPTURE_ENABLED to normalized.audioPacketCaptureEnabled,
            KEY_WIRELESS_MICROPHONE_ENCODING to normalized.wirelessMicrophoneEncoding.name,
            KEY_MANUFACTURER to normalized.manufacturer,
            KEY_MODEL to normalized.model,
            KEY_OEM_LABEL to normalized.oemLabel,
            KEY_WIDTH_PHYSICAL_MM to normalized.widthPhysicalMm,
            KEY_PHYSICAL_SIZE_BASIS to normalized.physicalSizeBasis.name,
            KEY_DOCK to normalized.dock.name,
            KEY_RIGHT_HAND_DRIVE to normalized.rightHandDrive,
            KEY_SAFE_AREA_DRAW_OUTSIDE to normalized.safeAreaDrawOutside,
            SAFE_AREAS_KEY to encodeSafeAreas(normalized.safeAreas),
        )
    }

    fun encodeSafeAreas(areas: Map<DisplaySize, DisplayArea>): Map<String, Map<String, Int>> =
        areas.mapKeys { (size, _) -> "${size.widthPixels}x${size.heightPixels}" }.mapValues { (_, area) ->
            mapOf("left" to area.left, "top" to area.top, "right" to area.right, "bottom" to area.bottom)
        }

    private fun decodeSafeArea(key: String, value: Map<*, *>): Pair<DisplaySize, DisplayArea>? {
        val (width, height) = key.split('x').map { it.toInt() }
        val left = (value["left"] as? Number)?.toInt() ?: return null
        val top = (value["top"] as? Number)?.toInt() ?: return null
        val right = (value["right"] as? Number)?.toInt() ?: return null
        val bottom = (value["bottom"] as? Number)?.toInt() ?: return null
        if (right <= left || bottom <= top || right > width || bottom > height) return null
        return DisplaySize(width, height) to DisplayArea(left, top, right, bottom)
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
            manufacturer = productIdentity.displayName,
            model = productIdentity.displayName,
            oemLabel =
                profile.presentation.defaultVehicleName
                    ?: productIdentity.displayName,
        )
        return defaults.copy(
            hevcEnabled = profile.video.hevcEnabledByDefault ?: defaults.hevcEnabled,
            wirelessMicrophoneEncoding = when (profile.microphone.wirelessPcmOnlyByDefault) {
                true -> WirelessMicrophoneEncoding.PCM_ONLY
                false -> WirelessMicrophoneEncoding.AUTOMATIC
                null -> defaults.wirelessMicrophoneEncoding
            },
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
