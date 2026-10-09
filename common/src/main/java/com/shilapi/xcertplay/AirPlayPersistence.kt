package com.shilapi.xcertplay

import android.content.Context
import android.content.SharedPreferences
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.CarPlayUiScale
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AudioTransportMode
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.airplay.SafeAreaCodec
import com.shilapi.xcertplay.airplay.SafeAreaRect
import com.shilapi.xcertplay.media.AudioOutputRoute
import com.shilapi.xcertplay.media.NavigationAudioRoute
import com.shilapi.xcertplay.media.MainMediaAudioBuffer
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver
import com.shilapi.xcertplay.transport.LockdownPairRecord
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** SharedPreferences persistence for the accessory identity and paired controllers. */
data class WirelessCarPlayDevice(
    val address: String,
    val name: String,
)

data class WirelessCarLifeDevice(
    val address: String,
    val name: String,
)

data class CarPlayAdvertisedIdentity(
    val vehicleName: String,
) {
    val manufacturer: String
        get() = AirPlayPersistence.CARPLAY_BRAND
    val modelIdentifier: String
        get() = AirPlayPersistence.CARPLAY_BRAND
    val oemIconLabel: String
        get() = vehicleName
}

object AirPlayPersistence {
    private const val PREFS = "xcertplay_airplay"
    private const val KEY_IDENT_PRIVATE = "identity_private"
    private const val KEY_IDENT_PUBLIC = "identity_public"
    private const val KEY_PAIRING_ID = "pairing_id"
    private const val KEY_PAIRING_IDS = "pairing_ids"
    private const val KEY_LOCKDOWN_HOST_ID = "lockdown_host_id"
    private const val KEY_LOCKDOWN_SYSTEM_BUID = "lockdown_system_buid"
    private const val KEY_LOCKDOWN_WIFI_MAC = "lockdown_wifi_mac"
    private const val KEY_LOCKDOWN_DEVICE_PUBLIC = "lockdown_device_public"
    private const val KEY_LOCKDOWN_DEVICE_CERT = "lockdown_device_cert"
    private const val KEY_LOCKDOWN_HOST_PRIVATE = "lockdown_host_private"
    private const val KEY_LOCKDOWN_HOST_CERT = "lockdown_host_cert"
    private const val KEY_LOCKDOWN_ROOT_PRIVATE = "lockdown_root_private"
    private const val KEY_LOCKDOWN_ROOT_CERT = "lockdown_root_cert"
    private const val KEY_DISPLAY_SCALE_TENTHS = "display_scale_tenths"
    private const val KEY_UI_SCALE_PERCENT = "ui_scale_percent"
    private const val KEY_CARPLAY_THEME_MODE = "carplay_theme_mode"
    private const val KEY_HEVC_ENABLED = "hevc_enabled"
    private const val KEY_HEVC_SOFTWARE_DECODER = "hevc_software_decoder"
    private const val KEY_ADVANCED_AUDIO_CHANNEL_MAPPING = "advanced_audio_channel_mapping"
    private const val KEY_MEDIA_AUDIO_TRANSPORT = "media_audio_transport"
    private const val KEY_PHONE_AUDIO_TRANSPORT = "phone_audio_transport"
    private const val KEY_MEDIA_AUDIO_STREAM_TYPE = "media_audio_stream_type"
    private const val KEY_PHONE_AUDIO_STREAM_TYPE = "phone_audio_stream_type"
    private const val KEY_ASSISTANT_AUDIO_STREAM_TYPE = "assistant_audio_stream_type"
    private const val KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS = "main_media_audio_buffer_duration_ms"
    private const val KEY_NAVIGATION_AUDIO_STREAM_TYPE = "navigation_audio_stream_type"
    private const val KEY_NAVIGATION_AUDIO_DUCKING_ENABLED = "navigation_audio_ducking_enabled"
    private const val KEY_STEERING_WHEEL_KEY_MAPPINGS = "steering_wheel_key_mappings"
    private const val KEY_APP_LANGUAGE = "app_language"
    private const val KEY_MEDIA_METRICS_ENABLED = "media_metrics_enabled"
    private const val KEY_AUDIO_DIAGNOSTICS_ENABLED = "audio_diagnostics_enabled"
    private const val KEY_CARPLAY_VEHICLE_NAME = "carplay_vehicle_name"
    private const val KEY_FPS = "display_fps"
    private const val KEY_SMOOTH_VIDEO = "smooth_video"
    private const val KEY_WIDTH_PHYSICAL_MM = "display_width_physical_mm"
    private const val KEY_PHYSICAL_SIZE_BASIS = "display_physical_size_basis"
    private const val KEY_MAX_DETECTED_WIDTH = "display_max_detected_width"
    private const val KEY_MAX_DETECTED_HEIGHT = "display_max_detected_height"
    private const val KEY_RIGHT_HAND_DRIVE = "right_hand_drive"
    private const val KEY_HIDE_TOP_BAR = "hide_top_bar"
    private const val KEY_HIDE_BOTTOM_BAR = "hide_bottom_bar"
    private const val KEY_SAFE_AREA_DRAW_OUTSIDE = "safe_area_draw_outside"
    private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
    private const val KEY_LOCATION_REPORTING_ENABLED = "location_reporting_enabled"
    private const val KEY_PROJECTION_PROTOCOL_MODE = "projection_protocol_mode"
    private const val KEY_WIRED_ENABLED = "wired_enabled"
    private const val KEY_WIRED_PROJECTION_MODE = "wired_projection_mode"
    private const val KEY_WIRELESS_ENABLED = "wireless_enabled"
    private const val KEY_WIRELESS_PROJECTION_MODE = "wireless_projection_mode"
    private const val KEY_WIRELESS_CARLIFE_NETWORK_MODE =
        "wireless_carlife_network_mode"
    private const val KEY_HUD_ENABLED = "hud_enabled"
    private const val KEY_STEERING_WHEEL_SIRI_ENABLED = "steering_wheel_siri_enabled"
    private const val KEY_WIRELESS_HOTSPOT_MODE = "wireless_hotspot_mode"
    private const val KEY_WIRELESS_BLUETOOTH_ADDRESS = "wireless_bluetooth_address"
    private const val KEY_WIRELESS_BLUETOOTH_NAME = "wireless_bluetooth_name"
    private const val KEY_WIRELESS_CARLIFE_BLUETOOTH_ADDRESS =
        "wireless_carlife_bluetooth_address"
    private const val KEY_WIRELESS_CARLIFE_BLUETOOTH_NAME =
        "wireless_carlife_bluetooth_name"
    private const val KEY_WIRELESS_CARPLAY_DEVICES = "wireless_carplay_devices"
    private const val KEY_WIRELESS_CARLIFE_DEVICES = "wireless_carlife_devices"
    private const val KEY_MANUAL_HOTSPOT_SSID = "manual_hotspot_ssid"
    private const val KEY_MANUAL_HOTSPOT_PASSPHRASE = "manual_hotspot_passphrase"
    private const val KEY_MANUAL_HOTSPOT_BAND = "manual_hotspot_band"
    private const val KEY_MANUAL_HOTSPOT_CHANNEL = "manual_hotspot_channel"
    private const val KEY_MANUAL_HOTSPOT_SECURITY = "manual_hotspot_security"
    private const val KEY_WIFI_SOFTAP_PREFER_5GHZ = "wifi_softap_prefer_5ghz"
    private const val KEY_WIFI_DIRECT_PREFER_5GHZ = "wifi_direct_prefer_5ghz"
    private const val SAFE_AREA_KEY_PREFIX = "safe_area_"
    private const val CUSTOM_ICON_FILE = "airplay-icon.png"

    const val CARPLAY_BRAND = "GeekPlay"
    const val DEFAULT_CARPLAY_VEHICLE_NAME = "GeekPlay"
    const val GKUI_DEFAULT_CARPLAY_VEHICLE_NAME = "GEELY"

    fun loadDisplayScaleTenths(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CarPlayDisplayScale.sanitize(
            prefs.getInt(KEY_DISPLAY_SCALE_TENTHS, CarPlayDisplayScale.DEFAULT_TENTHS),
        )
    }

    fun saveDisplayScaleTenths(context: Context, tenths: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_DISPLAY_SCALE_TENTHS, CarPlayDisplayScale.sanitize(tenths))
            .apply()
    }

    fun loadCarPlayThemeMode(context: Context): CarPlayThemeMode =
        CarPlayThemeMode.fromPersistedValue(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CARPLAY_THEME_MODE, null),
        )

    fun saveCarPlayThemeMode(context: Context, mode: CarPlayThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CARPLAY_THEME_MODE, mode.name)
            .apply()
    }

    internal fun observeCarPlayThemeMode(
        context: Context,
        onChanged: (CarPlayThemeMode) -> Unit,
    ): SharedPreferences.OnSharedPreferenceChangeListener {
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_CARPLAY_THEME_MODE) {
                onChanged(loadCarPlayThemeMode(context))
            }
        }.also(preferences::registerOnSharedPreferenceChangeListener)
    }

    internal fun stopObservingCarPlayThemeMode(
        context: Context,
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun loadHevcEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HEVC_ENABLED, false)

    fun loadUiScalePercent(context: Context): Int = CarPlayUiScale.sanitize(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_UI_SCALE_PERCENT, CarPlayUiScale.DEFAULT),
    )

    fun saveUiScalePercent(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_UI_SCALE_PERCENT, CarPlayUiScale.sanitize(percent)).apply()
    }

    fun saveHevcEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HEVC_ENABLED, enabled)
            .apply()
    }

    fun loadHevcSoftwareDecoderEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HEVC_SOFTWARE_DECODER, false)

    fun saveHevcSoftwareDecoderEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HEVC_SOFTWARE_DECODER, enabled)
            .apply()
    }

    fun loadAdvancedAudioChannelMapping(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ADVANCED_AUDIO_CHANNEL_MAPPING, false)

    fun saveAdvancedAudioChannelMapping(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ADVANCED_AUDIO_CHANNEL_MAPPING, enabled)
            .apply()
    }

    fun loadMediaAudioTransport(context: Context): AudioTransportMode =
        loadAudioTransport(context, KEY_MEDIA_AUDIO_TRANSPORT)

    fun saveMediaAudioTransport(context: Context, transport: AudioTransportMode) {
        saveAudioTransport(context, KEY_MEDIA_AUDIO_TRANSPORT, transport)
    }

    fun loadPhoneAudioTransport(context: Context): AudioTransportMode =
        loadAudioTransport(context, KEY_PHONE_AUDIO_TRANSPORT)

    fun savePhoneAudioTransport(context: Context, transport: AudioTransportMode) {
        saveAudioTransport(context, KEY_PHONE_AUDIO_TRANSPORT, transport)
    }

    private fun loadAudioTransport(context: Context, key: String): AudioTransportMode =
        AudioTransportMode.fromPersistedValue(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null),
        )

    private fun saveAudioTransport(
        context: Context,
        key: String,
        transport: AudioTransportMode,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, transport.name)
            .apply()
    }

    fun loadNavigationAudioStreamType(context: Context): Int = NavigationAudioRoute.sanitize(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(
            KEY_NAVIGATION_AUDIO_STREAM_TYPE,
            NavigationAudioRoute.DEFAULT_STREAM_TYPE,
        ),
    )

    fun loadMainMediaAudioBufferDurationMs(context: Context): Int =
        MainMediaAudioBuffer.sanitizeDurationMs(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS, MainMediaAudioBuffer.DEFAULT_DURATION_MS),
        )

    fun saveMainMediaAudioBufferDurationMs(context: Context, durationMs: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
                MainMediaAudioBuffer.sanitizeDurationMs(durationMs)).apply()
    }

    fun loadMediaAudioStreamType(context: Context): Int = loadAudioStreamType(
        context,
        KEY_MEDIA_AUDIO_STREAM_TYPE,
        AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
    )

    fun saveMediaAudioStreamType(context: Context, streamType: Int) {
        val sanitizedStreamType = AudioOutputRoute.sanitize(
            streamType,
            AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MEDIA_AUDIO_STREAM_TYPE, sanitizedStreamType)
            .apply()
    }

    fun loadPhoneAudioStreamType(context: Context): Int = loadAudioStreamType(
        context,
        KEY_PHONE_AUDIO_STREAM_TYPE,
        AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
    )

    fun savePhoneAudioStreamType(context: Context, streamType: Int) {
        saveAudioStreamType(
            context,
            KEY_PHONE_AUDIO_STREAM_TYPE,
            streamType,
            AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
        )
    }

    fun loadAssistantAudioStreamType(context: Context): Int = loadAudioStreamType(
        context,
        KEY_ASSISTANT_AUDIO_STREAM_TYPE,
        AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
    )

    fun saveAssistantAudioStreamType(context: Context, streamType: Int) {
        saveAudioStreamType(
            context,
            KEY_ASSISTANT_AUDIO_STREAM_TYPE,
            streamType,
            AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
        )
    }

    fun saveNavigationAudioStreamType(context: Context, streamType: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_NAVIGATION_AUDIO_STREAM_TYPE, NavigationAudioRoute.sanitize(streamType))
            .apply()
    }

    private fun loadAudioStreamType(
        context: Context,
        key: String,
        defaultStreamType: Int,
    ): Int = AudioOutputRoute.sanitize(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(key, defaultStreamType),
        defaultStreamType,
    )

    private fun saveAudioStreamType(
        context: Context,
        key: String,
        streamType: Int,
        defaultStreamType: Int,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(key, AudioOutputRoute.sanitize(streamType, defaultStreamType))
            .apply()
    }

    fun loadNavigationAudioDuckingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NAVIGATION_AUDIO_DUCKING_ENABLED, false)

    fun saveNavigationAudioDuckingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NAVIGATION_AUDIO_DUCKING_ENABLED, enabled)
            .apply()
    }

    internal fun loadSteeringWheelKeyMappings(context: Context): SteeringWheelKeyMappings {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_STEERING_WHEEL_KEY_MAPPINGS, null)
            ?: return SteeringWheelKeyMappings.DEFAULT
        return SteeringWheelKeyMappingsCodec.decode(encoded)
            ?: SteeringWheelKeyMappings.DEFAULT
    }

    internal fun saveSteeringWheelKeyMappings(
        context: Context,
        mappings: SteeringWheelKeyMappings,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STEERING_WHEEL_KEY_MAPPINGS, SteeringWheelKeyMappingsCodec.encode(mappings))
            .apply()
    }

    internal fun resetSteeringWheelKeyMappings(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_STEERING_WHEEL_KEY_MAPPINGS)
            .apply()
    }

    fun loadAppLanguage(context: Context): AppLanguage =
        AppLanguage.fromPreference(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, null),
        )

    fun saveAppLanguage(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_APP_LANGUAGE, language.preferenceValue)
            .apply()
    }

    fun loadMediaMetricsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_MEDIA_METRICS_ENABLED, false)

    fun saveMediaMetricsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_MEDIA_METRICS_ENABLED, enabled).apply()
    }

    fun loadAudioDiagnosticsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUDIO_DIAGNOSTICS_ENABLED, false)

    fun saveAudioDiagnosticsEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUDIO_DIAGNOSTICS_ENABLED, enabled).apply()
    }

    fun loadAutoStartOnBoot(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_START_ON_BOOT, false)

    fun saveAutoStartOnBoot(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_START_ON_BOOT, enabled)
            .apply()
    }

    fun loadLocationReportingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCATION_REPORTING_ENABLED, false)

    fun saveLocationReportingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_LOCATION_REPORTING_ENABLED, enabled)
            .apply()
    }

    fun loadProjectionProtocolMode(context: Context): ProjectionProtocolMode =
        ProjectionProtocolMode.fromPersistedValue(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PROJECTION_PROTOCOL_MODE, null),
        )

    fun saveProjectionProtocolMode(context: Context, mode: ProjectionProtocolMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROJECTION_PROTOCOL_MODE, mode.name)
            .apply()
    }

    fun loadWiredEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIRED_ENABLED, true)

    fun saveWiredEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WIRED_ENABLED, enabled)
            .apply()
    }

    fun loadWiredProjectionMode(context: Context): WiredProjectionMode =
        WiredProjectionMode.fromPersistedValue(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WIRED_PROJECTION_MODE, null),
        )

    fun saveWiredProjectionMode(context: Context, mode: WiredProjectionMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRED_PROJECTION_MODE, mode.name)
            .apply()
    }

    fun loadEffectiveWiredProjectionMode(context: Context): WiredProjectionMode =
        loadProjectionProtocolMode(context).effectiveWiredMode(
            loadWiredProjectionMode(context),
        )

    fun loadWirelessEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIRELESS_ENABLED, false)

    fun saveWirelessEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WIRELESS_ENABLED, enabled)
            .apply()
    }

    fun loadWirelessProjectionMode(context: Context): WirelessProjectionMode =
        WirelessProjectionMode.fromPersistedValue(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WIRELESS_PROJECTION_MODE, null),
        )

    fun saveWirelessProjectionMode(context: Context, mode: WirelessProjectionMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_PROJECTION_MODE, mode.name)
            .apply()
    }

    fun loadEffectiveWirelessProjectionMode(context: Context): WirelessProjectionMode =
        loadProjectionProtocolMode(context).effectiveWirelessMode(
            loadWirelessProjectionMode(context),
        )

    fun loadWirelessCarLifeNetworkMode(context: Context): WirelessHotspotMode =
        WirelessHotspotMode.entries.firstOrNull {
            it.name == context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_WIRELESS_CARLIFE_NETWORK_MODE, null)
        } ?: WirelessHotspotMode.HEAD_UNIT_HOTSPOT

    fun saveWirelessCarLifeNetworkMode(context: Context, mode: WirelessHotspotMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_CARLIFE_NETWORK_MODE, mode.name)
            .apply()
    }

    fun loadHudEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HUD_ENABLED, true)

    fun saveHudEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HUD_ENABLED, enabled)
            .apply()
    }

    fun loadSteeringWheelSiriEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_STEERING_WHEEL_SIRI_ENABLED, true)

    fun saveSteeringWheelSiriEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_STEERING_WHEEL_SIRI_ENABLED, enabled)
            .apply()
    }

    fun loadWirelessHotspotMode(context: Context): WirelessHotspotMode {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_HOTSPOT_MODE, null)
        val legacySoftAp = HeadUnitCapabilityResolver.read(context).legacySoftAp
        return WirelessHotspotMode.entries.firstOrNull { it.name == stored }
            ?: defaultWirelessHotspotMode(legacySoftAp)
    }

    fun saveWirelessHotspotMode(context: Context, mode: WirelessHotspotMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_HOTSPOT_MODE, mode.name)
            .apply()
    }

    internal fun defaultWirelessHotspotMode(legacySoftAp: Boolean): WirelessHotspotMode =
        if (legacySoftAp) {
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT
        } else {
            WirelessHotspotMode.WIFI_P2P
        }

    fun loadWirelessBluetoothAddress(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_BLUETOOTH_ADDRESS, "").orEmpty()

    fun saveWirelessBluetoothAddress(context: Context, address: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_BLUETOOTH_ADDRESS, address.trim())
            .apply()
    }

    fun loadWirelessBluetoothName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_BLUETOOTH_NAME, "").orEmpty()

    fun saveWirelessBluetoothName(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_BLUETOOTH_NAME, name.trim())
            .apply()
    }

    fun loadWirelessCarLifeBluetoothAddress(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_CARLIFE_BLUETOOTH_ADDRESS, "").orEmpty()

    fun saveWirelessCarLifeBluetoothAddress(context: Context, address: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_CARLIFE_BLUETOOTH_ADDRESS, address.trim())
            .apply()
    }

    fun loadWirelessCarLifeBluetoothName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_CARLIFE_BLUETOOTH_NAME, "").orEmpty()

    fun saveWirelessCarLifeBluetoothName(context: Context, name: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_CARLIFE_BLUETOOTH_NAME, name.trim())
            .apply()
    }

    fun loadWirelessCarPlayDevices(context: Context): List<WirelessCarPlayDevice> {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_CARPLAY_DEVICES, null)
            ?: return emptyList()
        return runCatching {
            val array = JSONArray(encoded)
            buildList {
                repeat(array.length()) { index ->
                    val item = array.optJSONObject(index) ?: return@repeat
                    val address = normalizeBluetoothAddress(item.optString("address"))
                        ?: return@repeat
                    add(
                        WirelessCarPlayDevice(
                            address = address,
                            name = item.optString("name").trim(),
                        ),
                    )
                }
            }.distinctBy(WirelessCarPlayDevice::address)
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun rememberWirelessCarPlayDevice(
        context: Context,
        device: WirelessCarPlayDevice,
    ) {
        val address = normalizeBluetoothAddress(device.address) ?: return
        val remembered = WirelessCarPlayDevice(address, device.name.trim())
        val devices = listOf(remembered) +
            loadWirelessCarPlayDevices(context).filterNot { it.address == address }
        saveWirelessCarPlayDevices(context, devices)
    }

    @Synchronized
    fun forgetWirelessCarPlayDevice(context: Context, address: String) {
        val normalized = normalizeBluetoothAddress(address) ?: return
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val devices = loadWirelessCarPlayDevices(context)
            .filterNot { it.address == normalized }
        val editor = preferences.edit()
            .putString(KEY_WIRELESS_CARPLAY_DEVICES, encodeWirelessCarPlayDevices(devices))
        if (
            normalizeBluetoothAddress(
                preferences.getString(KEY_WIRELESS_BLUETOOTH_ADDRESS, "").orEmpty(),
            ) == normalized
        ) {
            editor
                .remove(KEY_WIRELESS_BLUETOOTH_ADDRESS)
                .remove(KEY_WIRELESS_BLUETOOTH_NAME)
        }
        editor.apply()
    }

    fun loadWirelessCarLifeDevices(context: Context): List<WirelessCarLifeDevice> {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WIRELESS_CARLIFE_DEVICES, null)
            ?: return emptyList()
        return runCatching {
            val array = JSONArray(encoded)
            buildList {
                repeat(array.length()) { index ->
                    val item = array.optJSONObject(index) ?: return@repeat
                    val address = normalizeBluetoothAddress(item.optString("address"))
                        ?: return@repeat
                    add(
                        WirelessCarLifeDevice(
                            address = address,
                            name = item.optString("name").trim(),
                        ),
                    )
                }
            }.distinctBy(WirelessCarLifeDevice::address)
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun rememberWirelessCarLifeDevice(
        context: Context,
        device: WirelessCarLifeDevice,
    ) {
        val address = normalizeBluetoothAddress(device.address) ?: return
        val remembered = WirelessCarLifeDevice(address, device.name.trim())
        val devices = listOf(remembered) +
            loadWirelessCarLifeDevices(context).filterNot { it.address == address }
        saveWirelessCarLifeDevices(context, devices)
    }

    @Synchronized
    fun forgetWirelessCarLifeDevice(context: Context, address: String) {
        val normalized = normalizeBluetoothAddress(address) ?: return
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val devices = loadWirelessCarLifeDevices(context)
            .filterNot { it.address == normalized }
        val editor = preferences.edit()
            .putString(KEY_WIRELESS_CARLIFE_DEVICES, encodeWirelessCarLifeDevices(devices))
        if (
            normalizeBluetoothAddress(
                preferences.getString(KEY_WIRELESS_CARLIFE_BLUETOOTH_ADDRESS, "").orEmpty(),
            ) == normalized
        ) {
            editor
                .remove(KEY_WIRELESS_CARLIFE_BLUETOOTH_ADDRESS)
                .remove(KEY_WIRELESS_CARLIFE_BLUETOOTH_NAME)
        }
        editor.apply()
    }

    fun loadManualHotspotSsid(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_HOTSPOT_SSID, "").orEmpty()

    fun saveManualHotspotSsid(context: Context, ssid: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_SSID, ssid)
            .apply()
    }

    fun loadManualHotspotPassphrase(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_HOTSPOT_PASSPHRASE, "").orEmpty()

    fun saveManualHotspotPassphrase(context: Context, passphrase: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_PASSPHRASE, passphrase)
            .putString(
                KEY_MANUAL_HOTSPOT_SECURITY,
                ManualHotspotValidation.securityFor(passphrase).name,
            )
            .apply()
    }

    fun saveAndSelectManualHeadUnitHotspot(
        context: Context,
        ssid: String,
        passphrase: String,
    ) {
        val validationError = ManualHotspotValidation.validate(ssid, passphrase)
        require(validationError == null) { validationError.orEmpty() }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_SSID, ssid)
            .putString(KEY_MANUAL_HOTSPOT_PASSPHRASE, passphrase)
            .putString(
                KEY_MANUAL_HOTSPOT_SECURITY,
                ManualHotspotValidation.securityFor(passphrase).name,
            )
            .putString(KEY_MANUAL_HOTSPOT_BAND, ManualHotspotBand.AUTO.name)
            .putInt(KEY_MANUAL_HOTSPOT_CHANNEL, 0)
            .putString(
                KEY_WIRELESS_HOTSPOT_MODE,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT.name,
            )
            .apply()
    }

    fun saveAndSelectManualCarLifeHotspot(
        context: Context,
        ssid: String,
        passphrase: String,
    ) {
        val validationError = ManualHotspotValidation.validate(ssid, passphrase)
        require(validationError == null) { validationError.orEmpty() }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_SSID, ssid)
            .putString(KEY_MANUAL_HOTSPOT_PASSPHRASE, passphrase)
            .putString(
                KEY_MANUAL_HOTSPOT_SECURITY,
                ManualHotspotValidation.securityFor(passphrase).name,
            )
            .putString(KEY_MANUAL_HOTSPOT_BAND, ManualHotspotBand.AUTO.name)
            .putInt(KEY_MANUAL_HOTSPOT_CHANNEL, 0)
            .putString(
                KEY_WIRELESS_CARLIFE_NETWORK_MODE,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT.name,
            )
            .apply()
    }

    fun loadManualHotspotBand(context: Context): ManualHotspotBand {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_HOTSPOT_BAND, null)
        return ManualHotspotBand.entries.firstOrNull { it.name == stored } ?: ManualHotspotBand.AUTO
    }

    fun saveManualHotspotBand(context: Context, band: ManualHotspotBand) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_BAND, band.name)
            .apply()
    }

    fun loadManualHotspotChannel(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_MANUAL_HOTSPOT_CHANNEL, 0)
            .coerceIn(0, 196)

    fun saveManualHotspotChannel(context: Context, channel: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MANUAL_HOTSPOT_CHANNEL, channel.coerceIn(0, 196))
            .apply()
    }

    fun loadManualHotspotSecurity(context: Context): ManualHotspotSecurity {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_HOTSPOT_SECURITY, null)
        return ManualHotspotSecurity.entries.firstOrNull { it.name == stored }
            ?: ManualHotspotSecurity.WPA2
    }

    fun saveManualHotspotSecurity(context: Context, security: ManualHotspotSecurity) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MANUAL_HOTSPOT_SECURITY, security.name)
            .apply()
    }

    fun loadWifiSoftApPreferFiveGhz(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIFI_SOFTAP_PREFER_5GHZ, false)

    fun saveWifiSoftApPreferFiveGhz(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WIFI_SOFTAP_PREFER_5GHZ, enabled)
            .apply()
    }

    fun loadWifiDirectPreferFiveGhz(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIFI_DIRECT_PREFER_5GHZ, false)

    fun saveWifiDirectPreferFiveGhz(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_WIFI_DIRECT_PREFER_5GHZ, enabled)
            .apply()
    }

    fun loadCarPlayVehicleName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CARPLAY_VEHICLE_NAME, null)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?: defaultCarPlayVehicleName(context)

    fun saveCarPlayVehicleName(context: Context, vehicleName: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CARPLAY_VEHICLE_NAME, vehicleName)
            .apply()
    }

    fun loadCarPlayAdvertisedIdentity(context: Context): CarPlayAdvertisedIdentity {
        val vehicleName = loadCarPlayVehicleName(context)
        return CarPlayAdvertisedIdentity(vehicleName)
    }

    internal fun defaultCarPlayVehicleName(context: Context): String =
        if (HeadUnitCapabilityResolver.read(context).isGkui) {
            GKUI_DEFAULT_CARPLAY_VEHICLE_NAME
        } else {
            DEFAULT_CARPLAY_VEHICLE_NAME
        }

    fun loadFps(context: Context): Int = AirPlayDisplaySettings.sanitizeFps(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_FPS, 30),
    )

    fun saveFps(context: Context, fps: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FPS, AirPlayDisplaySettings.sanitizeFps(fps))
            .apply()
    }

    fun loadSmoothVideo(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SMOOTH_VIDEO, false)

    fun saveSmoothVideo(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SMOOTH_VIDEO, enabled)
            .apply()
    }

    fun loadWidthPhysicalMm(context: Context): Int =
        AirPlayDisplaySettings.sanitizeWidthPhysicalMm(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(
                KEY_WIDTH_PHYSICAL_MM,
                AirPlayDisplaySettings.DEFAULT_WIDTH_PHYSICAL_MM,
            ),
        )

    fun saveWidthPhysicalMm(context: Context, widthPhysicalMm: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(
                KEY_WIDTH_PHYSICAL_MM,
                AirPlayDisplaySettings.sanitizeWidthPhysicalMm(widthPhysicalMm),
            )
            .apply()
    }

    fun loadPhysicalSizeBasis(context: Context): AirPlayPhysicalSizeBasis {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PHYSICAL_SIZE_BASIS, null)
        return AirPlayPhysicalSizeBasis.entries.firstOrNull { it.name == stored }
            ?: AirPlayDisplaySettings.DEFAULT_PHYSICAL_SIZE_BASIS
    }

    fun savePhysicalSizeBasis(context: Context, basis: AirPlayPhysicalSizeBasis) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PHYSICAL_SIZE_BASIS, basis.name)
            .apply()
    }

    fun loadMaximumDetectedDisplay(context: Context): Pair<Int, Int> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_MAX_DETECTED_WIDTH, 0) to
            prefs.getInt(KEY_MAX_DETECTED_HEIGHT, 0)
    }

    fun saveMaximumDetectedDisplay(
        context: Context,
        widthPixels: Int,
        heightPixels: Int,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MAX_DETECTED_WIDTH, widthPixels.coerceAtLeast(0))
            .putInt(KEY_MAX_DETECTED_HEIGHT, heightPixels.coerceAtLeast(0))
            .apply()
    }

    fun loadRightHandDrive(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_RIGHT_HAND_DRIVE, false)

    fun saveRightHandDrive(context: Context, rightHandDrive: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_RIGHT_HAND_DRIVE, rightHandDrive)
            .apply()
    }

    fun loadHideTopBar(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIDE_TOP_BAR, true)

    fun saveHideTopBar(context: Context, hide: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HIDE_TOP_BAR, hide)
            .apply()
    }

    fun loadHideBottomBar(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIDE_BOTTOM_BAR, true)

    fun saveHideBottomBar(context: Context, hide: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HIDE_BOTTOM_BAR, hide)
            .apply()
    }

    fun loadSafeAreaDrawOutside(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SAFE_AREA_DRAW_OUTSIDE, true)

    fun saveSafeAreaDrawOutside(context: Context, drawOutside: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SAFE_AREA_DRAW_OUTSIDE, drawOutside)
            .apply()
    }

    fun loadSafeAreaRect(context: Context, widthPixels: Int, heightPixels: Int): SafeAreaRect? {
        require(widthPixels > 0 && heightPixels > 0) { "Activity dimensions must be positive" }
        return SafeAreaCodec.decode(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(safeAreaKey(widthPixels, heightPixels), null),
        )
    }

    fun saveSafeAreaRect(
        context: Context,
        activityWidthPixels: Int,
        activityHeightPixels: Int,
        rect: SafeAreaRect,
        commit: Boolean = false,
    ) {
        require(activityWidthPixels > 0 && activityHeightPixels > 0) {
            "Activity dimensions must be positive"
        }
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(
                safeAreaKey(activityWidthPixels, activityHeightPixels),
                SafeAreaCodec.encode(rect.clampTo(activityWidthPixels, activityHeightPixels)),
            )
        if (commit) editor.commit() else editor.apply()
    }

    fun clearSafeAreaRect(
        context: Context,
        activityWidthPixels: Int,
        activityHeightPixels: Int,
        commit: Boolean = false,
    ) {
        require(activityWidthPixels > 0 && activityHeightPixels > 0) {
            "Activity dimensions must be positive"
        }
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(safeAreaKey(activityWidthPixels, activityHeightPixels))
        if (commit) editor.commit() else editor.apply()
    }

    fun loadCustomAirPlayIconFile(context: Context): File? =
        File(context.filesDir, CUSTOM_ICON_FILE).takeIf { it.isFile }

    fun saveCustomAirPlayIcon(context: Context, encodedImage: ByteArray) {
        require(encodedImage.isNotEmpty()) { "AirPlay icon data must not be empty" }
        File(context.filesDir, CUSTOM_ICON_FILE).outputStream().use { output ->
            output.write(encodedImage)
        }
    }

    fun clearCustomAirPlayIcon(context: Context) {
        File(context.filesDir, CUSTOM_ICON_FILE).delete()
    }

    fun loadIdentity(context: Context): AirPlayIdentity {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val privateKey = prefs.getString(KEY_IDENT_PRIVATE, null)
        val publicKey = prefs.getString(KEY_IDENT_PUBLIC, null)
        val pairingId = prefs.getString(KEY_PAIRING_ID, null)
        if (privateKey != null && publicKey != null && pairingId != null) {
            return AirPlayIdentity(privateKey.decodeHex(), publicKey.decodeHex(), pairingId)
        }
        return AirPlayIdentity.generate().also { identity ->
            prefs.edit()
                .putString(KEY_IDENT_PRIVATE, identity.privateKey.toHex())
                .putString(KEY_IDENT_PUBLIC, identity.publicKey.toHex())
                .putString(KEY_PAIRING_ID, identity.pairingId)
                .apply()
        }
    }

    fun loadPairings(context: Context, onSave: (String, ByteArray) -> Unit): PairingStore {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val store = PairingStore(onSave)
        for (identifier in prefs.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty()) {
            prefs.getString("pairing.$identifier", null)?.let { store.save(identifier, it.decodeHex()) }
        }
        return store
    }

    fun savePairing(context: Context, identifier: String, longTermPublicKey: ByteArray) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val identifiers = prefs.getStringSet(KEY_PAIRING_IDS, emptySet()).orEmpty().toMutableSet()
        identifiers.add(identifier)
        prefs.edit()
            .putString("pairing.$identifier", longTermPublicKey.toHex())
            .putStringSet(KEY_PAIRING_IDS, identifiers)
            .apply()
    }

    private fun saveWirelessCarPlayDevices(
        context: Context,
        devices: List<WirelessCarPlayDevice>,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_CARPLAY_DEVICES, encodeWirelessCarPlayDevices(devices))
            .apply()
    }

    private fun encodeWirelessCarPlayDevices(
        devices: List<WirelessCarPlayDevice>,
    ): String = JSONArray().apply {
        devices.forEach { device ->
            put(
                JSONObject()
                    .put("address", device.address)
                    .put("name", device.name),
            )
        }
    }.toString()

    private fun saveWirelessCarLifeDevices(
        context: Context,
        devices: List<WirelessCarLifeDevice>,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIRELESS_CARLIFE_DEVICES, encodeWirelessCarLifeDevices(devices))
            .apply()
    }

    private fun encodeWirelessCarLifeDevices(
        devices: List<WirelessCarLifeDevice>,
    ): String = JSONArray().apply {
        devices.forEach { device ->
            put(
                JSONObject()
                    .put("address", device.address)
                    .put("name", device.name),
            )
        }
    }.toString()

    private fun normalizeBluetoothAddress(address: String): String? {
        val compact = address.trim()
            .replace(":", "")
            .replace("-", "")
            .uppercase(Locale.US)
        if (!compact.matches(Regex("^[0-9A-F]{12}$"))) return null
        return compact.chunked(2).joinToString(":")
    }

    fun loadLockdownRecord(context: Context): LockdownPairRecord? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hostId = prefs.getString(KEY_LOCKDOWN_HOST_ID, null) ?: return null
        val systemBuid = prefs.getString(KEY_LOCKDOWN_SYSTEM_BUID, null) ?: return null
        val wifiMac = prefs.getString(KEY_LOCKDOWN_WIFI_MAC, null) ?: return null
        val devicePublic = prefs.getString(KEY_LOCKDOWN_DEVICE_PUBLIC, null) ?: return null
        val deviceCert = prefs.getString(KEY_LOCKDOWN_DEVICE_CERT, null) ?: return null
        val hostPrivate = prefs.getString(KEY_LOCKDOWN_HOST_PRIVATE, null) ?: return null
        val hostCert = prefs.getString(KEY_LOCKDOWN_HOST_CERT, null) ?: return null
        val rootPrivate = prefs.getString(KEY_LOCKDOWN_ROOT_PRIVATE, null) ?: return null
        val rootCert = prefs.getString(KEY_LOCKDOWN_ROOT_CERT, null) ?: return null
        return try {
            LockdownPairRecord.restore(
                hostId = hostId,
                systemBuid = systemBuid,
                wifiMacAddress = wifiMac,
                devicePublicKeyPem = devicePublic.decodeHex(),
                deviceCertificatePem = deviceCert.decodeHex(),
                hostPrivateKeyPem = hostPrivate.decodeHex(),
                hostCertificatePem = hostCert.decodeHex(),
                rootPrivateKeyPem = rootPrivate.decodeHex(),
                rootCertificatePem = rootCert.decodeHex(),
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveLockdownRecord(context: Context, record: LockdownPairRecord) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LOCKDOWN_HOST_ID, record.hostId)
            .putString(KEY_LOCKDOWN_SYSTEM_BUID, record.systemBuid)
            .putString(KEY_LOCKDOWN_WIFI_MAC, record.wifiMacAddress)
            .putString(KEY_LOCKDOWN_DEVICE_PUBLIC, record.devicePublicKeyPem.toHex())
            .putString(KEY_LOCKDOWN_DEVICE_CERT, record.deviceCertificatePem.toHex())
            .putString(KEY_LOCKDOWN_HOST_PRIVATE, record.hostPrivateKeyPem.toHex())
            .putString(KEY_LOCKDOWN_HOST_CERT, record.hostCertificatePem.toHex())
            .putString(KEY_LOCKDOWN_ROOT_PRIVATE, record.rootPrivateKeyPem.toHex())
            .putString(KEY_LOCKDOWN_ROOT_CERT, record.rootCertificatePem.toHex())
            .apply()
    }

    fun clearLockdownRecord(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_LOCKDOWN_HOST_ID)
            .remove(KEY_LOCKDOWN_SYSTEM_BUID)
            .remove(KEY_LOCKDOWN_WIFI_MAC)
            .remove(KEY_LOCKDOWN_DEVICE_PUBLIC)
            .remove(KEY_LOCKDOWN_DEVICE_CERT)
            .remove(KEY_LOCKDOWN_HOST_PRIVATE)
            .remove(KEY_LOCKDOWN_HOST_CERT)
            .remove(KEY_LOCKDOWN_ROOT_PRIVATE)
            .remove(KEY_LOCKDOWN_ROOT_CERT)
            .apply()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.decodeHex(): ByteArray {
        require(length % 2 == 0) { "hex string must have even length" }
        return ByteArray(length / 2) { index ->
            substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    private fun safeAreaKey(widthPixels: Int, heightPixels: Int): String =
        "$SAFE_AREA_KEY_PREFIX${widthPixels}x$heightPixels"
}
