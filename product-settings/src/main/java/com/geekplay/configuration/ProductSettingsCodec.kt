package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId

sealed interface ProductSettingsDecodeResult {
    data class Current(val settings: ProductSettings) : ProductSettingsDecodeResult
    data class Reset(val settings: ProductSettings) : ProductSettingsDecodeResult
}

/**
 * Current-format product settings codec.
 *
 * Only the current schema is interpreted. Missing or non-current data resets atomically to the
 * current defaults; no alternate decode paths exist.
 */
object ProductSettingsCodec {
    const val KEY_SCHEMA_VERSION = "settings_schema_version"
    const val KEY_UI_ID = "host_ui_id"
    const val KEY_SELECTED_PROTOCOL = "selected_protocol"
    const val KEY_PROTOCOL_METHOD_PREFIX = "selected_method."
    const val KEY_DISABLED_METHOD_PREFIX = "disabled_method."
    const val KEY_DISABLED_PROTOCOL_PREFIX = "disabled_protocol."

    private const val KEY_HOST_APPEARANCE = "host_appearance"
    private const val KEY_DEBUG_LOGS_ENABLED = "debug_logs_enabled"
    private const val KEY_MEDIA_METRICS_ENABLED = "media_metrics_enabled"
    private const val KEY_MORE_GESTURES_TO_SETTINGS = "more_gestures_to_settings"
    private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
    private const val KEY_HIDE_TOP_BAR = "hide_top_bar"
    private const val KEY_HIDE_BOTTOM_BAR = "hide_bottom_bar"

    private const val KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS =
        "main_media_audio_buffer_duration_ms"
    private const val KEY_FPS = "display_fps"
    private const val KEY_NAVIGATION_AUDIO_POLICY = "navigation_audio_policy"

    private const val KEY_METHOD_NETWORK_PREFIX = "method_network."

    fun decode(
        values: Map<String, *>,
        defaults: ProductSettings,
    ): ProductSettingsDecodeResult {
        val normalizedDefaults = defaults.normalized()
        val sourceVersion = values.int(KEY_SCHEMA_VERSION, 0)
        if (sourceVersion != ProductSettings.CURRENT_SCHEMA_VERSION) {
            return ProductSettingsDecodeResult.Reset(normalizedDefaults)
        }

        val projectionDefaults = normalizedDefaults.projection
        val hostDefaults = normalizedDefaults.host
        val audioDefaults = normalizedDefaults.audio
        val performanceDefaults = normalizedDefaults.performance
        val selectedProtocol = values.protocolOrNull(KEY_SELECTED_PROTOCOL)
            ?: return ProductSettingsDecodeResult.Reset(normalizedDefaults)
        val selectedMethods = values.methods(
            projectionDefaults.selectedMethodByProtocol,
        )
        if (selectedProtocol !in selectedMethods) {
            return ProductSettingsDecodeResult.Reset(normalizedDefaults)
        }
        val settings = ProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = selectedProtocol,
                selectedMethodByProtocol = selectedMethods,
                methodEnabledOverrides = values.disabledMethods(),
                protocolEnabledOverrides = values.disabledProtocols(),
            ),
            host = HostSettings(
                uiMode = values.hostUiId(KEY_UI_ID, hostDefaults.uiMode),
                appearance = values.enum(KEY_HOST_APPEARANCE, hostDefaults.appearance),
                debugLogsEnabled =
                    values.boolean(KEY_DEBUG_LOGS_ENABLED, hostDefaults.debugLogsEnabled),
                mediaMetricsEnabled =
                    values.boolean(KEY_MEDIA_METRICS_ENABLED, hostDefaults.mediaMetricsEnabled),
                moreGesturesToSettings =
                    values.boolean(
                        KEY_MORE_GESTURES_TO_SETTINGS,
                        hostDefaults.moreGesturesToSettings,
                    ),
                autoStartOnBoot =
                    values.boolean(KEY_AUTO_START_ON_BOOT, hostDefaults.autoStartOnBoot),
                hideTopBar = values.boolean(KEY_HIDE_TOP_BAR, hostDefaults.hideTopBar),
                hideBottomBar = values.boolean(KEY_HIDE_BOTTOM_BAR, hostDefaults.hideBottomBar),
            ),
            audio = ProjectionAudioSettings(
                navigationAudioPolicy =
                    values.enum(
                        KEY_NAVIGATION_AUDIO_POLICY,
                        audioDefaults.navigationAudioPolicy,
                    ),
            ),
            performance = ProjectionPerformanceSettings(
                mainMediaAudioBufferDurationMs =
                    values.int(
                        KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
                        performanceDefaults.mainMediaAudioBufferDurationMs,
                    ),
                targetVideoFrameRate =
                    values.int(KEY_FPS, performanceDefaults.targetVideoFrameRate),
            ),
            networkSettingsByMethod = values.methodNetworks(
                normalizedDefaults.networkSettingsByMethod,
            ),
        ).normalized()

        return ProductSettingsDecodeResult.Current(settings)
    }

    fun encode(settings: ProductSettings): Map<String, Any> {
        val normalized = settings.normalized()
        val projection = normalized.projection
        val host = normalized.host
        val audio = normalized.audio
        val performance = normalized.performance
        return linkedMapOf<String, Any>(
            KEY_SCHEMA_VERSION to ProductSettings.CURRENT_SCHEMA_VERSION,
            KEY_UI_ID to host.uiMode.value,
            KEY_SELECTED_PROTOCOL to projection.selectedProtocol.value,
            KEY_HOST_APPEARANCE to host.appearance.name,
            KEY_DEBUG_LOGS_ENABLED to host.debugLogsEnabled,
            KEY_MEDIA_METRICS_ENABLED to host.mediaMetricsEnabled,
            KEY_MORE_GESTURES_TO_SETTINGS to host.moreGesturesToSettings,
            KEY_AUTO_START_ON_BOOT to host.autoStartOnBoot,
            KEY_HIDE_TOP_BAR to host.hideTopBar,
            KEY_HIDE_BOTTOM_BAR to host.hideBottomBar,
            KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS to
                performance.mainMediaAudioBufferDurationMs,
            KEY_FPS to performance.targetVideoFrameRate,
            KEY_NAVIGATION_AUDIO_POLICY to audio.navigationAudioPolicy.name,
        ).apply {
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
            normalized.networkSettingsByMethod.entries
                .sortedBy { it.key.protocol.value + "/" + it.key.method.value }
                .forEach { (method, network) ->
                    put(methodNetworkKey(method, "mode"), network.wirelessHotspotMode.name)
                    put(methodNetworkKey(method, "ssid"), network.manualHotspotSsid)
                    put(methodNetworkKey(method, "passphrase"), network.manualHotspotPassphrase)
                    put(methodNetworkKey(method, "band"), network.manualHotspotBand.name)
                    put(methodNetworkKey(method, "channel"), network.manualHotspotChannel)
                    put(methodNetworkKey(method, "security"), network.manualHotspotSecurity.name)
                }
        }
    }

    private fun methodNetworkKey(method: ConnectionMethodKey, field: String): String =
        KEY_METHOD_NETWORK_PREFIX + method.protocol.value + "." + method.method.value + "." + field

    private fun Map<String, *>.methodNetworks(
        defaults: Map<ConnectionMethodKey, ProjectionNetworkSettings>,
    ): Map<ConnectionMethodKey, ProjectionNetworkSettings> {
        val grouped = linkedMapOf<ConnectionMethodKey, MutableMap<String, Any>>()
        for ((key, value) in this) {
            if (!key.startsWith(KEY_METHOD_NETWORK_PREFIX)) continue
            val identity = key.removePrefix(KEY_METHOD_NETWORK_PREFIX)
            val first = identity.indexOf('.')
            val last = identity.lastIndexOf('.')
            if (first <= 0 || last <= first + 1 || last == identity.lastIndex) continue
            val method = runCatching {
                ConnectionMethodKey(
                    ProtocolId(identity.substring(0, first)),
                    ConnectionMethodId(identity.substring(first + 1, last)),
                )
            }.getOrNull() ?: continue
            grouped.getOrPut(method, ::linkedMapOf)[identity.substring(last + 1)] = value as Any
        }
        val output = defaults.toMutableMap()
        grouped.forEach { (method, values) ->
            val baseline = defaults[method] ?: ProjectionNetworkSettings()
            output[method] = ProjectionNetworkSettings(
                wirelessHotspotMode = values.enum("mode", baseline.wirelessHotspotMode),
                manualHotspotSsid = values.string("ssid", baseline.manualHotspotSsid),
                manualHotspotPassphrase = values.string("passphrase", baseline.manualHotspotPassphrase),
                manualHotspotBand = values.enum("band", baseline.manualHotspotBand),
                manualHotspotChannel = values.int("channel", baseline.manualHotspotChannel),
                manualHotspotSecurity = values.enum("security", baseline.manualHotspotSecurity),
            )
        }
        return output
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

    private fun Map<String, *>.protocolOrNull(key: String): ProtocolId? =
        (this[key] as? String)
            ?.let { value -> runCatching { ProtocolId(value) }.getOrNull() }

    private fun Map<String, *>.hostUiId(key: String, default: HostUiId): HostUiId =
        (this[key] as? String)
            ?.let { value -> runCatching { HostUiId(value) }.getOrNull() }
            ?: default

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
