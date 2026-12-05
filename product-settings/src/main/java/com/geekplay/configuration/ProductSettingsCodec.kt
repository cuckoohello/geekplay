package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.input.VehicleInputCommand

/**
 * Typed product mapping. The shared schema preserves compatible fields across document versions.
 */
object ProductSettingsCodec {
    const val KEY_SELECTED_PROTOCOL = "selected_protocol"
    const val KEY_PROTOCOL_METHOD_PREFIX = "selected_method."
    const val KEY_DISABLED_METHOD_PREFIX = "disabled_method."
    const val KEY_DISABLED_PROTOCOL_PREFIX = "disabled_protocol."

    private const val KEY_HOST_APPEARANCE = "host_appearance"
    private const val KEY_DEBUG_LOGS_ENABLED = "debug_logs_enabled"
    private const val KEY_MEDIA_METRICS_ENABLED = "media_metrics_enabled"
    private const val KEY_RETURN_METHOD = "projection_return_method"
    private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
    private const val KEY_AUTOMATIC_UPDATE_CHECK = "automatic_update_check_enabled"
    private const val KEY_USAGE_STATISTICS = "usage_statistics_enabled"
    private const val KEY_HIDE_TOP_BAR = "hide_top_bar"
    private const val KEY_HIDE_BOTTOM_BAR = "hide_bottom_bar"

    private const val KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS =
        "main_media_audio_buffer_duration_ms"
    private const val KEY_FPS = "display_fps"
    private const val KEY_NAVIGATION_AUDIO_POLICY = "navigation_audio_policy"
    private const val KEY_MICROPHONE_GAIN_PERCENT = "microphone_gain_percent"
    private const val AUDIO_OUTPUTS = "audio_outputs"
    private const val KEY_LOCATION_REPORTING_ENABLED = "location_reporting_enabled"
    private const val KEY_STEERING_WHEEL_MAPPINGS_PRESENT = "steering_wheel_mappings_present"
    private const val KEY_STEERING_WHEEL_MAPPING_PREFIX = "steering_wheel_mapping."

    private const val KEY_HUD_ENABLED = "hud_enabled"
    private const val KEY_VOICE_KEY_TAKEOVER_ENABLED = "voice_key_takeover_enabled"
    private const val HOTSPOT = "manual_hotspot."
    private const val KEY_METHOD_NETWORK_PREFIX = "method_network."
    private val identity = "[a-z][a-z0-9-]*"
    private val networkPrefix = "^method_network\\.$identity\\.$identity\\."
    val schema = SettingsSchema.ObjectValue(
        properties = mapOf(
            KEY_HUD_ENABLED to SettingsSchema.BooleanValue,
            KEY_VOICE_KEY_TAKEOVER_ENABLED to SettingsSchema.BooleanValue,
            "${HOTSPOT}ssid" to SettingsSchema.StringValue(maxLength = 32),
            "${HOTSPOT}passphrase" to SettingsSchema.StringValue(maxLength = 63),
            "${HOTSPOT}band" to settingsEnum<ManualHotspotBand>(),
            "${HOTSPOT}security" to settingsEnum<ManualHotspotSecurity>(),
            "${HOTSPOT}channel" to SettingsSchema.IntegerValue(0, 196),
            KEY_SELECTED_PROTOCOL to SettingsSchema.StringValue(pattern = "^$identity$"),
            KEY_HOST_APPEARANCE to settingsEnum<HostAppearance>(),
            KEY_DEBUG_LOGS_ENABLED to SettingsSchema.BooleanValue,
            KEY_MEDIA_METRICS_ENABLED to SettingsSchema.BooleanValue,
            KEY_RETURN_METHOD to settingsEnum<ProjectionReturnMethod>(),
            KEY_AUTO_START_ON_BOOT to SettingsSchema.BooleanValue,
            KEY_AUTOMATIC_UPDATE_CHECK to SettingsSchema.BooleanValue,
            KEY_USAGE_STATISTICS to SettingsSchema.BooleanValue,
            KEY_HIDE_TOP_BAR to SettingsSchema.BooleanValue,
            KEY_HIDE_BOTTOM_BAR to SettingsSchema.BooleanValue,
            KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS to SettingsSchema.IntegerValue(100, 1_000, 100),
            KEY_FPS to SettingsSchema.IntegerValue(
                ProjectionPerformanceSettings.MIN_TARGET_VIDEO_FRAME_RATE,
                ProjectionPerformanceSettings.MAX_TARGET_VIDEO_FRAME_RATE,
                ProjectionPerformanceSettings.TARGET_VIDEO_FRAME_RATE_STEP,
            ),
            KEY_NAVIGATION_AUDIO_POLICY to SettingsSchema.StringValue(
                choices = setOf("MIX", "DUCK", "SOFTWARE", "HARDWARE"),
            ),
            KEY_MICROPHONE_GAIN_PERCENT to SettingsSchema.IntegerValue(
                ProjectionAudioSettings.MIN_MICROPHONE_GAIN_PERCENT,
                ProjectionAudioSettings.MAX_MICROPHONE_GAIN_PERCENT,
            ),
            AUDIO_OUTPUTS to AudioOutputSettingsCodec.schema,
            KEY_LOCATION_REPORTING_ENABLED to SettingsSchema.BooleanValue,
            KEY_STEERING_WHEEL_MAPPINGS_PRESENT to SettingsSchema.BooleanValue,
        ),
        patterns = mapOf(
            "^selected_method\\.$identity$" to SettingsSchema.StringValue(pattern = "^$identity$"),
            "^disabled_method\\.$identity\\.$identity$" to SettingsSchema.BooleanValue,
            "^disabled_protocol\\.$identity$" to SettingsSchema.BooleanValue,
            "^steering_wheel_mapping\\.[0-9]+$" to settingsEnum<VehicleInputCommand>(),
            "${networkPrefix}mode$" to settingsEnum<WirelessHotspotMode>(),
        ),
    )

    fun decode(
        values: Map<String, *>,
        defaults: ProductSettings,
    ): ProductSettings {
        val normalizedDefaults = defaults.normalized()
        val compatible = schema.compatibleValues(values)

        val projectionDefaults = normalizedDefaults.projection
        val hostDefaults = normalizedDefaults.host
        val audioDefaults = normalizedDefaults.audio
        val performanceDefaults = normalizedDefaults.performance
        val selectedProtocol = compatible.protocolOrNull(KEY_SELECTED_PROTOCOL)
            ?: projectionDefaults.selectedProtocol
        val selectedMethods = compatible.methods(
            projectionDefaults.selectedMethodByProtocol,
        )
        val projection = ProjectionSettings(
            selectedProtocol = selectedProtocol.takeIf { it in selectedMethods } ?: projectionDefaults.selectedProtocol,
            selectedMethodByProtocol = selectedMethods,
            methodEnabledOverrides = compatible.disabledMethods(),
            protocolEnabledOverrides = compatible.disabledProtocols(),
        )
        val networks = compatible.methodNetworkModes(normalizedDefaults.networkModesByMethod)
        val fallback = normalizedDefaults.manualHotspot
        val hotspot = ManualHotspotSettings(
            ssid = compatible.string("${HOTSPOT}ssid", fallback.ssid),
            passphrase = compatible.string("${HOTSPOT}passphrase", fallback.passphrase),
            band = compatible.enum("${HOTSPOT}band", fallback.band),
            channel = compatible.int("${HOTSPOT}channel", fallback.channel),
            security = compatible.enum("${HOTSPOT}security", fallback.security),
        )
        val settings = ProductSettings(
            projection = projection,
            host = HostSettings(
                appearance = compatible.enum(KEY_HOST_APPEARANCE, hostDefaults.appearance),
                debugLogsEnabled =
                    compatible.boolean(KEY_DEBUG_LOGS_ENABLED, hostDefaults.debugLogsEnabled),
                mediaMetricsEnabled =
                    compatible.boolean(KEY_MEDIA_METRICS_ENABLED, hostDefaults.mediaMetricsEnabled),
                returnMethod = compatible.enum(KEY_RETURN_METHOD, hostDefaults.returnMethod),
                autoStartOnBoot =
                    compatible.boolean(KEY_AUTO_START_ON_BOOT, hostDefaults.autoStartOnBoot),
                automaticUpdateCheckEnabled = compatible.boolean(KEY_AUTOMATIC_UPDATE_CHECK, hostDefaults.automaticUpdateCheckEnabled),
                usageStatisticsEnabled = compatible.boolean(KEY_USAGE_STATISTICS, hostDefaults.usageStatisticsEnabled),
                hideTopBar = compatible.boolean(KEY_HIDE_TOP_BAR, hostDefaults.hideTopBar),
                hideBottomBar = compatible.boolean(KEY_HIDE_BOTTOM_BAR, hostDefaults.hideBottomBar),
                hudEnabled = compatible.boolean(KEY_HUD_ENABLED, hostDefaults.hudEnabled),
                voiceKeyTakeoverEnabled = compatible.boolean(
                    KEY_VOICE_KEY_TAKEOVER_ENABLED, hostDefaults.voiceKeyTakeoverEnabled,
                ),
            ),
            audio = ProjectionAudioSettings(
                microphoneGainPercent = compatible.int(KEY_MICROPHONE_GAIN_PERCENT, audioDefaults.microphoneGainPercent),
                navigationAudioPolicy =
                    when (val raw = compatible[KEY_NAVIGATION_AUDIO_POLICY] as? String) {
                        "DUCK" -> com.geekplay.vehicle.audio.NavigationAudioPolicy.HARDWARE
                        null -> audioDefaults.navigationAudioPolicy
                        else -> runCatching {
                            com.geekplay.vehicle.audio.NavigationAudioPolicy.valueOf(raw)
                        }.getOrDefault(audioDefaults.navigationAudioPolicy)
                    },
                outputs = AudioOutputSettingsCodec.decode((compatible[AUDIO_OUTPUTS] as? Map<*, *>)
                    ?.entries?.associate { it.key as String to it.value }.orEmpty(), audioDefaults.outputs),
            ),
            location = ProjectionLocationSettings(
                reportingEnabled =
                    compatible.boolean(
                        KEY_LOCATION_REPORTING_ENABLED,
                        normalizedDefaults.location.reportingEnabled,
                    ),
            ),
            steeringWheel = SteeringWheelSettings().withMappings(
                compatible.steeringWheelMappings(
                    normalizedDefaults.steeringWheel.keyMappings,
                ),
            ),
            performance = ProjectionPerformanceSettings(
                mainMediaAudioBufferDurationMs =
                    compatible.int(
                        KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
                        performanceDefaults.mainMediaAudioBufferDurationMs,
                    ),
                targetVideoFrameRate =
                    compatible.int(KEY_FPS, performanceDefaults.targetVideoFrameRate),
            ),
            networkModesByMethod = networks,
            manualHotspot = hotspot,
        ).normalized()

        return settings
    }

    fun encode(settings: ProductSettings): Map<String, Any> {
        val normalized = settings.normalized()
        val projection = normalized.projection
        val host = normalized.host
        val audio = normalized.audio
        val performance = normalized.performance
        return linkedMapOf<String, Any>(
            KEY_SELECTED_PROTOCOL to projection.selectedProtocol.value,
            KEY_HUD_ENABLED to host.hudEnabled,
            KEY_VOICE_KEY_TAKEOVER_ENABLED to host.voiceKeyTakeoverEnabled,
            "${HOTSPOT}ssid" to normalized.manualHotspot.ssid,
            "${HOTSPOT}passphrase" to normalized.manualHotspot.passphrase,
            "${HOTSPOT}band" to normalized.manualHotspot.band.name,
            "${HOTSPOT}channel" to normalized.manualHotspot.channel,
            "${HOTSPOT}security" to normalized.manualHotspot.security.name,
            KEY_HOST_APPEARANCE to host.appearance.name,
            KEY_DEBUG_LOGS_ENABLED to host.debugLogsEnabled,
            KEY_MEDIA_METRICS_ENABLED to host.mediaMetricsEnabled,
            KEY_RETURN_METHOD to host.returnMethod.name,
            KEY_AUTO_START_ON_BOOT to host.autoStartOnBoot,
            KEY_AUTOMATIC_UPDATE_CHECK to host.automaticUpdateCheckEnabled,
            KEY_USAGE_STATISTICS to host.usageStatisticsEnabled,
            KEY_HIDE_TOP_BAR to host.hideTopBar,
            KEY_HIDE_BOTTOM_BAR to host.hideBottomBar,
            KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS to
                performance.mainMediaAudioBufferDurationMs,
            KEY_FPS to performance.targetVideoFrameRate,
            KEY_NAVIGATION_AUDIO_POLICY to audio.navigationAudioPolicy.name,
            KEY_MICROPHONE_GAIN_PERCENT to audio.microphoneGainPercent,
            AUDIO_OUTPUTS to AudioOutputSettingsCodec.encode(audio.outputs),
            KEY_LOCATION_REPORTING_ENABLED to normalized.location.reportingEnabled,
            KEY_STEERING_WHEEL_MAPPINGS_PRESENT to true,
        ).apply {
            normalized.steeringWheel.keyMappings.forEach { (keyCode, command) ->
                put("$KEY_STEERING_WHEEL_MAPPING_PREFIX$keyCode", command.name)
            }
            projection.selectedMethodByProtocol.entries
                .sortedBy { it.key.value }
                .forEach { (protocol, method) ->
                    put(KEY_PROTOCOL_METHOD_PREFIX + protocol.value, method.value)
                }
            projection.methodEnabledOverrides.entries
                .filter { !it.value }
                .sortedBy { it.key.protocol.value + "/" + it.key.method.value }
                .forEach { (method, _) ->
                    put(disabledMethodKey(method), true)
                }
            projection.protocolEnabledOverrides.entries
                .filter { !it.value }
                .sortedBy { it.key.value }
                .forEach { (protocol, _) ->
                    put(KEY_DISABLED_PROTOCOL_PREFIX + protocol.value, true)
                }
            normalized.networkModesByMethod.entries
                .sortedBy { it.key.protocol.value + "/" + it.key.method.value }
                .forEach { (method, mode) ->
                    put(methodNetworkKey(method, "mode"), mode.name)
                }
        }
    }

    private fun methodNetworkKey(method: ConnectionMethodKey, field: String): String =
        KEY_METHOD_NETWORK_PREFIX + method.protocol.value + "." + method.method.value + "." + field

    private fun Map<String, *>.methodNetworkModes(
        defaults: Map<ConnectionMethodKey, WirelessHotspotMode>,
    ): Map<ConnectionMethodKey, WirelessHotspotMode> = buildMap {
        putAll(defaults)
        for ((key, value) in this@methodNetworkModes) {
            if (!key.startsWith(KEY_METHOD_NETWORK_PREFIX) || !key.endsWith(".mode")) continue
            val identity = key.removePrefix(KEY_METHOD_NETWORK_PREFIX).removeSuffix(".mode")
            val method = ConnectionMethodKey(
                ProtocolId(identity.substringBefore('.')),
                ConnectionMethodId(identity.substringAfter('.')),
            )
            put(method, WirelessHotspotMode.valueOf(value as String))
        }
    }

    private fun disabledMethodKey(method: ConnectionMethodKey): String =
        KEY_DISABLED_METHOD_PREFIX +
            method.protocol.value + "." + method.method.value

    private fun Map<String, *>.methods(
        defaults: Map<ProtocolId, ConnectionMethodId>,
    ): Map<ProtocolId, ConnectionMethodId> {
        val stored = linkedMapOf<ProtocolId, ConnectionMethodId>()
        for ((key, value) in this) {
            if (!key.startsWith(KEY_PROTOCOL_METHOD_PREFIX)) continue
            val protocol = runCatching {
                ProtocolId(key.removePrefix(KEY_PROTOCOL_METHOD_PREFIX))
            }.getOrNull() ?: continue
            val method = (value as? String)?.let {
                runCatching { ConnectionMethodId(it) }.getOrNull()
            } ?: continue
            stored[protocol] = method
        }
        return defaults + stored
    }

    private fun Map<String, *>.disabledMethods(): Map<ConnectionMethodKey, Boolean> =
        buildMap {
            this@disabledMethods.forEach { (key, value) ->
                if (
                    !key.startsWith(KEY_DISABLED_METHOD_PREFIX) ||
                    value != true
                ) {
                    return@forEach
                }
                val identity = key.removePrefix(KEY_DISABLED_METHOD_PREFIX)
                val separator = identity.indexOf('.')
                if (separator <= 0 || separator == identity.lastIndex) return@forEach
                val protocol = runCatching {
                    ProtocolId(identity.substring(0, separator))
                }.getOrNull() ?: return@forEach
                val method = runCatching {
                    ConnectionMethodId(identity.substring(separator + 1))
                }.getOrNull() ?: return@forEach
                put(ConnectionMethodKey(protocol, method), false)
            }
        }

    private fun Map<String, *>.disabledProtocols(): Map<ProtocolId, Boolean> =
        buildMap {
            this@disabledProtocols.forEach { (key, value) ->
                if (
                    !key.startsWith(KEY_DISABLED_PROTOCOL_PREFIX) ||
                    value != true
                ) {
                    return@forEach
                }
                val protocol = runCatching {
                    ProtocolId(key.removePrefix(KEY_DISABLED_PROTOCOL_PREFIX))
                }.getOrNull() ?: return@forEach
                put(protocol, false)
            }
        }

    private fun Map<String, *>.steeringWheelMappings(
        defaults: Map<Int, VehicleInputCommand>,
    ): Map<Int, VehicleInputCommand> {
        val hasStoredMappings =
            boolean(KEY_STEERING_WHEEL_MAPPINGS_PRESENT, false) ||
                keys.any { it.startsWith(KEY_STEERING_WHEEL_MAPPING_PREFIX) }
        if (!hasStoredMappings) return defaults
        return entries
            .asSequence()
            .filter { (key, _) -> key.startsWith(KEY_STEERING_WHEEL_MAPPING_PREFIX) }
            .mapNotNull { (key, value) ->
                val keyCode = key.removePrefix(KEY_STEERING_WHEEL_MAPPING_PREFIX).toIntOrNull()
                    ?: return@mapNotNull null
                if (keyCode !in SteeringWheelSettings.MIN_KEY_CODE..SteeringWheelSettings.MAX_KEY_CODE) {
                    return@mapNotNull null
                }
                val command = (value as? String)?.let { stored ->
                    VehicleInputCommand.entries.firstOrNull { it.name == stored }
                } ?: return@mapNotNull null
                keyCode to command
            }
            .toMap()
    }

    private fun Map<String, *>.protocolOrNull(key: String): ProtocolId? =
        (this[key] as? String)
            ?.let { value -> runCatching { ProtocolId(value) }.getOrNull() }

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
