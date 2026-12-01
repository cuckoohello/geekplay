package com.geekplay.configuration

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInputCommand
import java.util.Collections

enum class HostAppearance {
    AUTO,
    LIGHT,
    DARK,
    ;

    fun resolveDark(systemDark: Boolean): Boolean =
        when (this) {
            AUTO -> systemDark
            LIGHT -> false
            DARK -> true
        }
}

class ProjectionSettings(
    val selectedProtocol: ProtocolId,
    selectedMethodByProtocol: Map<ProtocolId, ConnectionMethodId>,
    methodEnabledOverrides: Map<ConnectionMethodKey, Boolean> = emptyMap(),
    protocolEnabledOverrides: Map<ProtocolId, Boolean> = emptyMap(),
) {
    val selectedMethodByProtocol: Map<ProtocolId, ConnectionMethodId> =
        Collections.unmodifiableMap(LinkedHashMap(selectedMethodByProtocol))
    val methodEnabledOverrides: Map<ConnectionMethodKey, Boolean> =
        Collections.unmodifiableMap(LinkedHashMap(methodEnabledOverrides))
    val protocolEnabledOverrides: Map<ProtocolId, Boolean> =
        Collections.unmodifiableMap(LinkedHashMap(protocolEnabledOverrides))

    init {
        require(selectedProtocol in this.selectedMethodByProtocol) {
            "Selected protocol ${selectedProtocol.value} has no configured connection method"
        }
        require(this.methodEnabledOverrides.values.none { it }) {
            "Enabled methods must not be stored as redundant overrides"
        }
        require(this.protocolEnabledOverrides.values.none { it }) {
            "Enabled protocols must not be stored as redundant overrides"
        }
    }

    fun methodOrNull(protocol: ProtocolId): ConnectionMethodId? =
        selectedMethodByProtocol[protocol]

    fun methodFor(protocol: ProtocolId): ConnectionMethodId =
        requireNotNull(selectedMethodByProtocol[protocol]) {
            "Protocol ${protocol.value} has no configured connection method"
        }

    fun methodKeyOrNull(protocol: ProtocolId): ConnectionMethodKey? =
        methodOrNull(protocol)?.let { ConnectionMethodKey(protocol, it) }

    fun methodKeyFor(protocol: ProtocolId): ConnectionMethodKey =
        ConnectionMethodKey(protocol, methodFor(protocol))

    fun withMethod(
        protocol: ProtocolId,
        method: ConnectionMethodId,
    ): ProjectionSettings = copy(
        selectedMethodByProtocol = selectedMethodByProtocol + (protocol to method),
    )

    fun withMethod(method: ConnectionMethodKey): ProjectionSettings =
        copy(
            selectedProtocol = method.protocol,
            selectedMethodByProtocol =
                selectedMethodByProtocol + (method.protocol to method.method),
        )

    fun withProtocol(protocol: ProtocolId): ProjectionSettings {
        require(protocol in selectedMethodByProtocol) {
            "Protocol ${protocol.value} has no configured connection method"
        }
        return copy(selectedProtocol = protocol)
    }

    fun isProtocolEnabled(protocol: ProtocolId): Boolean =
        protocolEnabledOverrides[protocol] ?: true

    fun isMethodConfiguredEnabled(method: ConnectionMethodKey): Boolean =
        methodEnabledOverrides[method] ?: true

    fun withProtocolEnabled(
        protocol: ProtocolId,
        enabled: Boolean,
    ): ProjectionSettings {
        require(protocol in selectedMethodByProtocol) {
            "Protocol ${protocol.value} has no configured connection method"
        }
        return copy(
            protocolEnabledOverrides =
                if (enabled) {
                    protocolEnabledOverrides - protocol
                } else {
                    protocolEnabledOverrides + (protocol to false)
                },
        )
    }

    fun isMethodEnabled(method: ConnectionMethodKey): Boolean =
        isProtocolEnabled(method.protocol) &&
            isMethodConfiguredEnabled(method)

    fun withMethodEnabled(
        method: ConnectionMethodKey,
        enabled: Boolean,
    ): ProjectionSettings = copy(
        methodEnabledOverrides =
            if (enabled) {
                methodEnabledOverrides - method
            } else {
                methodEnabledOverrides + (method to false)
            },
    )

    fun withMethodsEnabled(
        methods: Collection<ConnectionMethodKey>,
        enabled: Boolean,
    ): ProjectionSettings {
        require(methods.isNotEmpty()) { "At least one connection method is required" }
        require(methods.map(ConnectionMethodKey::protocol).distinct().size == 1) {
            "A connection-kind toggle cannot span protocols"
        }
        return copy(
            methodEnabledOverrides =
                if (enabled) {
                    methodEnabledOverrides - methods.toSet()
                } else {
                    methodEnabledOverrides + methods.associateWith { false }
                },
        )
    }

    fun copy(
        selectedProtocol: ProtocolId = this.selectedProtocol,
        selectedMethodByProtocol: Map<ProtocolId, ConnectionMethodId> =
            this.selectedMethodByProtocol,
        methodEnabledOverrides: Map<ConnectionMethodKey, Boolean> =
            this.methodEnabledOverrides,
        protocolEnabledOverrides: Map<ProtocolId, Boolean> =
            this.protocolEnabledOverrides,
    ): ProjectionSettings = ProjectionSettings(
        selectedProtocol = selectedProtocol,
        selectedMethodByProtocol = selectedMethodByProtocol,
        methodEnabledOverrides = methodEnabledOverrides,
        protocolEnabledOverrides = protocolEnabledOverrides,
    )

    override fun equals(other: Any?): Boolean =
        other is ProjectionSettings &&
            selectedProtocol == other.selectedProtocol &&
            selectedMethodByProtocol == other.selectedMethodByProtocol &&
            methodEnabledOverrides == other.methodEnabledOverrides &&
            protocolEnabledOverrides == other.protocolEnabledOverrides

    override fun hashCode(): Int {
        var result = selectedProtocol.hashCode()
        result = 31 * result + selectedMethodByProtocol.hashCode()
        result = 31 * result + methodEnabledOverrides.hashCode()
        result = 31 * result + protocolEnabledOverrides.hashCode()
        return result
    }

    override fun toString(): String =
        "ProjectionSettings(selectedProtocol=$selectedProtocol, " +
            "selectedMethodByProtocol=$selectedMethodByProtocol, " +
            "methodEnabledOverrides=$methodEnabledOverrides, " +
            "protocolEnabledOverrides=$protocolEnabledOverrides)"
}

enum class WirelessHotspotMode {
    WIFI_P2P,
    LOCAL_ONLY_HOTSPOT,
    MANUAL,
}

enum class ManualHotspotBand {
    AUTO,
    GHZ_2_4,
    GHZ_5,
}

enum class ManualHotspotSecurity {
    OPEN,
    WPA2,
    WPA3_TRANSITION,
    WPA3,
}

data class ProjectionAudioSettings(
    val navigationAudioPolicy: NavigationAudioPolicy = NavigationAudioPolicy.MIX,
)

data class ProjectionLocationSettings(
    val reportingEnabled: Boolean = false,
)

data class SteeringWheelBinding(
    val keyCode: Int,
    val command: VehicleInputCommand,
) {
    init {
        require(keyCode in SteeringWheelSettings.MIN_KEY_CODE..SteeringWheelSettings.MAX_KEY_CODE) {
            "Invalid Android key code"
        }
    }
}

data class SteeringWheelSettings(
    val bindings: List<SteeringWheelBinding> = DEFAULT_BINDINGS,
) {
    val keyMappings: Map<Int, VehicleInputCommand>
        get() = bindings.associate { it.keyCode to it.command }

    fun learn(keyCode: Int, command: VehicleInputCommand): SteeringWheelSettings {
        require(keyCode in MIN_KEY_CODE..MAX_KEY_CODE) { "Invalid Android key code" }
        return SteeringWheelSettings(
            bindings
                .filterNot { it.command == command || it.keyCode == keyCode } +
                SteeringWheelBinding(keyCode, command),
        )
    }

    fun without(command: VehicleInputCommand): SteeringWheelSettings =
        SteeringWheelSettings(bindings.filterNot { it.command == command })

    fun withMappings(keyMappings: Map<Int, VehicleInputCommand>): SteeringWheelSettings =
        SteeringWheelSettings(
            keyMappings.entries
                .sortedBy(Map.Entry<Int, VehicleInputCommand>::key)
                .map { SteeringWheelBinding(it.key, it.value) },
        )

    companion object {
        const val MIN_KEY_CODE = 1
        const val MAX_KEY_CODE = 1_000

        val DEFAULT_BINDINGS: List<SteeringWheelBinding> = listOf(
            SteeringWheelBinding(85, VehicleInputCommand.MEDIA_PLAY_PAUSE),
            SteeringWheelBinding(87, VehicleInputCommand.MEDIA_NEXT),
            SteeringWheelBinding(88, VehicleInputCommand.MEDIA_PREVIOUS),
            SteeringWheelBinding(89, VehicleInputCommand.MEDIA_PREVIOUS),
            SteeringWheelBinding(219, VehicleInputCommand.VOICE_ASSISTANT),
            SteeringWheelBinding(231, VehicleInputCommand.VOICE_ASSISTANT),
        )

        fun defaults(): SteeringWheelSettings = SteeringWheelSettings(DEFAULT_BINDINGS)
    }
}

data class ProjectionPerformanceSettings(
    val mainMediaAudioBufferDurationMs: Int = DEFAULT_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
    val targetVideoFrameRate: Int = DEFAULT_TARGET_VIDEO_FRAME_RATE,
) {
    fun normalized(): ProjectionPerformanceSettings = copy(
        mainMediaAudioBufferDurationMs = snapToStep(
            value = mainMediaAudioBufferDurationMs,
            minimum = MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
            maximum = MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS,
            step = MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS,
        ),
        targetVideoFrameRate = snapToStep(
            value = targetVideoFrameRate,
            minimum = MIN_TARGET_VIDEO_FRAME_RATE,
            maximum = MAX_TARGET_VIDEO_FRAME_RATE,
            step = TARGET_VIDEO_FRAME_RATE_STEP,
        ),
    )

    companion object {
        const val MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS = 100
        const val MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS = 1_000
        const val MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS = 100
        const val DEFAULT_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS = 300
        const val MIN_TARGET_VIDEO_FRAME_RATE = 30
        const val MAX_TARGET_VIDEO_FRAME_RATE = 60
        const val TARGET_VIDEO_FRAME_RATE_STEP = 5
        const val DEFAULT_TARGET_VIDEO_FRAME_RATE = MAX_TARGET_VIDEO_FRAME_RATE

        private fun snapToStep(
            value: Int,
            minimum: Int,
            maximum: Int,
            step: Int,
        ): Int {
            val clamped = value.coerceIn(minimum, maximum)
            return (((clamped - minimum) + step / 2) / step) * step + minimum
        }
    }
}

fun isManualHotspotChannelCompatible(band: ManualHotspotBand, channel: Int): Boolean =
    when (band) {
        ManualHotspotBand.AUTO -> channel in 1..196
        ManualHotspotBand.GHZ_2_4 -> channel in 1..14
        ManualHotspotBand.GHZ_5 -> channel in 32..177
    }

enum class ManualHotspotValidationError {
    SSID_REQUIRED,
    SSID_TOO_LONG,
    SSID_CONTAINS_NUL,
    CHANNEL_OUT_OF_RANGE,
    CHANNEL_INCOMPATIBLE_WITH_BAND,
    PASSPHRASE_CONTAINS_NUL,
    OPEN_NETWORK_HAS_PASSPHRASE,
    SECURE_PASSPHRASE_LENGTH,
}

data class HostSettings(
    val appearance: HostAppearance = HostAppearance.AUTO,
    val debugLogsEnabled: Boolean = false,
    val mediaMetricsEnabled: Boolean = false,
    val moreGesturesToSettings: Boolean = false,
    val autoStartOnBoot: Boolean = false,
    val hideTopBar: Boolean = true,
    val hideBottomBar: Boolean = true,
)

data class ProjectionNetworkSettings(
    val wirelessHotspotMode: WirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
    val manualHotspotSsid: String = "",
    val manualHotspotPassphrase: String = "",
    val manualHotspotBand: ManualHotspotBand = ManualHotspotBand.AUTO,
    val manualHotspotChannel: Int = 0,
    val manualHotspotSecurity: ManualHotspotSecurity = ManualHotspotSecurity.OPEN,
) {
    fun normalized(): ProjectionNetworkSettings = copy(
        manualHotspotChannel = manualHotspotChannel.coerceIn(0, MAX_WIFI_CHANNEL),
    )

    companion object {
        const val MAX_WIFI_CHANNEL = 196
    }
}

fun ProjectionNetworkSettings.manualHotspotValidationError():
    ManualHotspotValidationError? = when {
    manualHotspotSsid.isBlank() ->
        ManualHotspotValidationError.SSID_REQUIRED
    manualHotspotSsid.encodeToByteArray().size > 32 ->
        ManualHotspotValidationError.SSID_TOO_LONG
    '\u0000' in manualHotspotSsid ->
        ManualHotspotValidationError.SSID_CONTAINS_NUL
    manualHotspotChannel !in 0..ProjectionNetworkSettings.MAX_WIFI_CHANNEL ->
        ManualHotspotValidationError.CHANNEL_OUT_OF_RANGE
    manualHotspotChannel != 0 &&
        !isManualHotspotChannelCompatible(manualHotspotBand, manualHotspotChannel) ->
        ManualHotspotValidationError.CHANNEL_INCOMPATIBLE_WITH_BAND
    '\u0000' in manualHotspotPassphrase ->
        ManualHotspotValidationError.PASSPHRASE_CONTAINS_NUL
    manualHotspotSecurity == ManualHotspotSecurity.OPEN &&
        manualHotspotPassphrase.isNotEmpty() ->
        ManualHotspotValidationError.OPEN_NETWORK_HAS_PASSPHRASE
    manualHotspotSecurity != ManualHotspotSecurity.OPEN &&
        manualHotspotPassphrase.length !in 8..63 ->
        ManualHotspotValidationError.SECURE_PASSPHRASE_LENGTH
    else -> null
}

class ProductSettings(
    val projection: ProjectionSettings,
    val host: HostSettings,
    val audio: ProjectionAudioSettings = ProjectionAudioSettings(),
    val performance: ProjectionPerformanceSettings = ProjectionPerformanceSettings(),
    val location: ProjectionLocationSettings = ProjectionLocationSettings(),
    val steeringWheel: SteeringWheelSettings = SteeringWheelSettings(),
    networkSettingsByMethod: Map<ConnectionMethodKey, ProjectionNetworkSettings> = emptyMap(),
) {
    val networkSettingsByMethod: Map<ConnectionMethodKey, ProjectionNetworkSettings> =
        Collections.unmodifiableMap(LinkedHashMap(networkSettingsByMethod))

    /** Network intent belongs to the exact connection method, never globally to a protocol. */
    fun networkFor(method: ConnectionMethodKey): ProjectionNetworkSettings =
        networkSettingsByMethod[method] ?: ProjectionNetworkSettings()

    fun withNetwork(
        method: ConnectionMethodKey,
        settings: ProjectionNetworkSettings,
    ): ProductSettings = copy(
        networkSettingsByMethod = networkSettingsByMethod + (method to settings),
    )

    fun normalized(): ProductSettings = copy(
        performance = performance.normalized(),
        networkSettingsByMethod = networkSettingsByMethod.mapValues { (_, value) ->
            value.normalized()
        },
    )

    fun copy(
        projection: ProjectionSettings = this.projection,
        host: HostSettings = this.host,
        audio: ProjectionAudioSettings = this.audio,
        performance: ProjectionPerformanceSettings = this.performance,
        location: ProjectionLocationSettings = this.location,
        steeringWheel: SteeringWheelSettings = this.steeringWheel,
        networkSettingsByMethod: Map<ConnectionMethodKey, ProjectionNetworkSettings> =
            this.networkSettingsByMethod,
    ): ProductSettings =
        ProductSettings(
            projection = projection,
            host = host,
            audio = audio,
            performance = performance,
            location = location,
            steeringWheel = steeringWheel,
            networkSettingsByMethod = networkSettingsByMethod,
        )

    override fun equals(other: Any?): Boolean =
        other is ProductSettings &&
            projection == other.projection &&
            host == other.host &&
            audio == other.audio &&
            performance == other.performance &&
            location == other.location &&
            steeringWheel == other.steeringWheel &&
            networkSettingsByMethod == other.networkSettingsByMethod

    override fun hashCode(): Int {
        var result = projection.hashCode()
        result = 31 * result + host.hashCode()
        result = 31 * result + audio.hashCode()
        result = 31 * result + performance.hashCode()
        result = 31 * result + location.hashCode()
        result = 31 * result + steeringWheel.hashCode()
        result = 31 * result + networkSettingsByMethod.hashCode()
        return result
    }

    override fun toString(): String =
        "ProductSettings(projection=$projection, host=$host, " +
            "audio=$audio, performance=$performance, location=$location, " +
            "steeringWheel=$steeringWheel, " +
            "networkSettingsByMethod=$networkSettingsByMethod)"

    companion object {
        /** First clean-install storage format of the current architecture. */
        const val CURRENT_SCHEMA_VERSION = 3
    }
}
