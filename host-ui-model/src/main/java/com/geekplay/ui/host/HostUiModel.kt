package com.geekplay.ui.host

import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionLocationSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionAvailability
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionOffer
import com.geekplay.projection.ConnectionStartDecision
import com.geekplay.projection.ConnectionStartPolicy
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.input.VehicleInputCommand

class HostSafeAreaEditorUiState(
    val sourceSize: DisplaySize,
    val area: DisplayArea,
    val onChange: (DisplayArea) -> Unit = {},
    val onSave: (DisplayArea) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onClose: () -> Unit = {},
) {
    override fun equals(other: Any?): Boolean =
        other is HostSafeAreaEditorUiState &&
            sourceSize == other.sourceSize &&
            area == other.area

    override fun hashCode(): Int = 31 * sourceSize.hashCode() + area.hashCode()

    override fun toString(): String =
        "HostSafeAreaEditorUiState(sourceSize=$sourceSize, area=$area)"
}

data class HostMicrophoneTestUiState(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val peakPercent: Int = 0,
    val status: String = "",
)

enum class HostDaytimeRunningLightStatus {
    UNAVAILABLE,
    LOADING,
    READY,
    POWER_STATE_UNAVAILABLE,
    POWER_STATE_NOT_READY,
    UPDATING,
    READ_FAILED,
    COMMAND_REJECTED,
    NOT_CONFIRMED,
}

data class HostDaytimeRunningLightUiState(
    val supported: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = false,
    val status: HostDaytimeRunningLightStatus =
        HostDaytimeRunningLightStatus.UNAVAILABLE,
)

data class HostDiagnosticRow(
    val label: String,
    val value: String,
)

data class HostProjectionControllerMaintenanceUiState(
    val supported: Boolean = false,
    val loading: Boolean = false,
    val status: String = "",
    val rows: List<HostDiagnosticRow> = emptyList(),
    val canRepair: Boolean = false,
    val canRestoreOriginal: Boolean = false,
    /** Human-readable current maintenance stage; empty when no stage is running. */
    val progressLabel: String = "",
)

enum class HostConnectionPhase {
    IDLE,
    CONNECTING,
    CONNECTED,
    STOPPING,
    FAILED,
}

/**
 * Coarse, user-visible progress of a connection attempt.
 *
 * Protocols own their detailed state machines; this is the only progress vocabulary the shared
 * host presents, so a new protocol cannot invent a parallel progress UI. A null step means the
 * host has no progress fact and must not draw one.
 */
enum class HostConnectionStep {
    DEVICE,
    NETWORK,
    AUTHENTICATION,
    STARTING,
}

enum class HostRepairStageState { RUNNING, FAILED }

/**
 * One milestone of an in-flight head-unit controller repair.
 *
 * [stageCode] is the backend's stable wire value used for logs and fallback copy; [stageLabel] is
 * the localized explanation shown to the user.
 */
data class HostRepairProgressUiState(
    val stageCode: String,
    val stageLabel: String,
    /** Zero-based ladder position; -1 means the backend has not reached the first step yet. */
    val stepIndex: Int,
    val state: HostRepairStageState = HostRepairStageState.RUNNING,
)

enum class HostConnectionSetupAction {
    OPEN_BLUETOOTH_SETTINGS,
    OPEN_WIFI_SETTINGS,
    OPEN_HOTSPOT_SETTINGS,
    OPEN_LOCATION_SETTINGS;

    val requiresConfirmation: Boolean
        get() = this == OPEN_HOTSPOT_SETTINGS || this == OPEN_LOCATION_SETTINGS
}

data class HostConnectionCapability(
    val kind: ConnectionMethodKind,
    val available: Boolean,
    val unavailableReason: String? = null,
    val methodKey: com.geekplay.projection.ConnectionMethodKey,
    val initiation: com.geekplay.projection.ConnectionInitiation,
    val protocolDisplayName: String,
    val methodDisplayName: String,
    val connectionDisplayName: String,
    val wiredSettings: HostWiredConnectionSettings? = null,
    val connectionHelp: String,
    val networkModes: Set<com.geekplay.configuration.WirelessHotspotMode> = emptySet(),
    val setupAction: HostConnectionSetupAction? = null,
) {
    val protocol: ProtocolId
        get() = methodKey.protocol

    init {
        require(protocolDisplayName.isNotBlank())
        require(methodDisplayName.isNotBlank())
        require(connectionDisplayName.isNotBlank())
        require(connectionHelp.isNotBlank())
        require(
            (kind == ConnectionMethodKind.USB) ==
                (initiation == com.geekplay.projection.ConnectionInitiation.USB_ATTACH),
        ) {
            "Capability ${methodKey.method.value} has inconsistent kind and initiation"
        }
        require((kind == ConnectionMethodKind.USB) == (wiredSettings != null)) {
            "Only USB method ${methodKey.method.value} may own wired settings copy"
        }
    }
}

data class HostWiredConnectionSettings(
    val title: String,
    val description: String,
) {
    init {
        require(title.isNotBlank())
        require(description.isNotBlank())
    }
}

/**
 * Protocol-level choice shown by host UIs.
 *
 * A protocol is available when at least one of its concrete connection methods is available.
 * Keeping this separate from [HostConnectionCapability] prevents the UI from treating an
 * arbitrary wired or wireless method as the protocol itself.
 */
data class HostProtocolChoice(
    val protocol: ProtocolId,
    val displayName: String,
    val selectable: Boolean,
) {
    init {
        require(displayName.isNotBlank())
    }
}

fun List<HostConnectionCapability>.toHostProtocolChoices(): List<HostProtocolChoice> =
    groupBy(HostConnectionCapability::protocol).map { (protocol, methods) ->
        val displayNames = methods.map(HostConnectionCapability::protocolDisplayName).distinct()
        require(displayNames.size == 1) {
            "Protocol ${protocol.value} has inconsistent display names: $displayNames"
        }
        val available = methods.any(HostConnectionCapability::available)
        HostProtocolChoice(
            protocol = protocol,
            displayName = displayNames.single(),
            selectable = available,
        )
    }

data class HostWirelessProjectionCandidate(
    val id: String,
    val name: String,
    val detail: String,
    val methodKey: com.geekplay.projection.ConnectionMethodKey,
)

data class HostConnectionDiscoveryUiState(
    val candidates: List<HostWirelessProjectionCandidate> = emptyList(),
    val selectedCandidateIds:
        Map<com.geekplay.projection.ConnectionMethodKey, String> = emptyMap(),
    val refreshingMethods:
        Set<com.geekplay.projection.ConnectionMethodKey> = emptySet(),
    val failedMethods:
        Set<com.geekplay.projection.ConnectionMethodKey> = emptySet(),
    val setupRequiredMethods:
        Set<com.geekplay.projection.ConnectionMethodKey> = emptySet(),
    val unavailableMethods:
        Set<com.geekplay.projection.ConnectionMethodKey> = emptySet(),
    val permissionRequiredMethods: Set<ConnectionMethodKey> = emptySet(),
) {
    fun selectedCandidateId(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): String? = selectedCandidateIds[method]

    fun candidates(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): List<HostWirelessProjectionCandidate> =
        candidates.filter { it.methodKey == method }

    fun effectiveCandidateId(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): String? {
        val offered = candidates(method)
        return selectedCandidateId(method)
            ?.takeIf { selected -> offered.any { it.id == selected } }
            ?: offered.singleOrNull()?.id
    }

    fun isRefreshing(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = method in refreshingMethods

    fun hasFailed(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = method in failedMethods

    fun requiresSetup(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = method in setupRequiredMethods

    fun isUnavailable(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): Boolean = method in unavailableMethods
}

enum class HostDisplayRecoveryStage { RECONNECTING, WAITING_FOR_FRAME, FAILED }

data class HostConnectionUiState(
    val phase: HostConnectionPhase = HostConnectionPhase.IDLE,
    val activeMethod: com.geekplay.projection.ConnectionMethodKey? = null,
    val status: String = "",
    val detail: String = "",
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
    val capabilities: List<HostConnectionCapability> = emptyList(),
    val connectEnabled: Boolean = true,
    val disconnectEnabled: Boolean = false,
    /** Coarse progress of the current attempt; null when no progress fact exists. */
    val step: HostConnectionStep? = null,
    val returnToProjectionEnabled: Boolean = false,
    val discovery: HostConnectionDiscoveryUiState = HostConnectionDiscoveryUiState(),
    /** The last failed attempt is not an active resource owner. */
    val failedMethod: com.geekplay.projection.ConnectionMethodKey? = null,
    val originalHotspot: Map<com.geekplay.projection.ConnectionMethodKey, HostOriginalHotspot> = emptyMap(),
    val requiredSetupAction: HostConnectionSetupAction? = null,
    val displayRecovery: HostDisplayRecoveryStage? = null,
    /** Non-null only while a controller repair is running or has just failed. */
    val repair: HostRepairProgressUiState? = null,
) {
    val registeredProtocolChoices: List<HostProtocolChoice> =
        capabilities.toHostProtocolChoices()

    fun protocolChoices(projection: ProjectionSettings): List<HostProtocolChoice> =
        registeredProtocolChoices.map { choice ->
            choice.copy(
                selectable =
                    choice.selectable &&
                        projection.isProtocolEnabled(choice.protocol),
            )
        }

    fun capability(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): HostConnectionCapability? =
        capabilities.firstOrNull { it.methodKey == method }

    fun selectedCandidateId(
        method: com.geekplay.projection.ConnectionMethodKey,
    ): String? = discovery.effectiveCandidateId(method)
}

enum class HostOriginalHotspot { STARTS_ON_CONNECT, OBSERVED_RUNNING, MANUAL }

data class HostUiState(
    val settingsOpen: Boolean,
    val safeAreaEditorOpen: Boolean,
    val debugLogsEnabled: Boolean,
    val projection: ProjectionSettings,
    val connection: HostConnectionUiState = HostConnectionUiState(),
    val mediaMuted: Boolean = false,
    val appUpdate: HostAppUpdateUiState = HostAppUpdateUiState(),
    val returnMethod: com.geekplay.configuration.ProjectionReturnMethod =
        com.geekplay.configuration.ProjectionReturnMethod.SCREEN_BUTTON,
    val connectionStatusOpen: Boolean = false,
) {
    val protocolChoices: List<HostProtocolChoice> =
        connection.protocolChoices(projection)

    val showsProjection: Boolean
        get() = connection.phase == HostConnectionPhase.CONNECTED &&
            connection.displayRecovery == null &&
            !connectionStatusOpen && !settingsOpen && !safeAreaEditorOpen
}

sealed interface HostUiCommand

fun HostConnectionUiState.allowsSettingsChange(
    command: HostSettingsCommand,
    currentHost: HostSettings,
): Boolean {
    if (command == HostSettingsCommand.Save || command == HostSettingsCommand.Cancel ||
        command == HostSettingsCommand.Persist || command == HostSettingsCommand.EndTransientInteraction ||
        command == HostSettingsCommand.StopAudioChannelSample ||
        command is HostSettingsCommand.ObserveLocationPage ||
        command is HostSettingsCommand.SetUsageStatisticsEnabled ||
        command is HostSettingsCommand.ForgetAutoConnectDevice) return true
    if (command is HostSettingsCommand.ChangeAutomaticUpdateCheck) return true
    if (phase == HostConnectionPhase.CONNECTING || phase == HostConnectionPhase.STOPPING) return false
    if (phase != HostConnectionPhase.CONNECTED && !disconnectEnabled) return true
    return when (command) {
        is HostSettingsCommand.ChangeAudio -> true
        is HostSettingsCommand.ChangeHost ->
            command.value.hideTopBar == currentHost.hideTopBar &&
                command.value.hideBottomBar == currentHost.hideBottomBar &&
                command.value.hudEnabled == currentHost.hudEnabled
        else -> false
    }
}

sealed interface HostSettingsCommand : HostUiCommand {
    data class ChangeAutomaticUpdateCheck(val enabled: Boolean) : HostSettingsCommand
    data class SetUsageStatisticsEnabled(val enabled: Boolean) : HostSettingsCommand
    data class ForgetAutoConnectDevice(val protocolId: ProtocolId, val bluetoothAddress: String) : HostSettingsCommand

    data class SetProtocolEnabled(
        val protocolId: ProtocolId,
        val enabled: Boolean,
    ) : HostSettingsCommand

    data class SetConnectionKindEnabled(
        val protocolId: ProtocolId,
        val kind: ConnectionMethodKind,
        val enabled: Boolean,
    ) : HostSettingsCommand

    data class ChangeHost(
        val value: HostSettings,
    ) : HostSettingsCommand

    data class ChangeAudio(
        val value: ProjectionAudioSettings,
    ) : HostSettingsCommand

    data class SelectAudioChannel(
        val role: com.geekplay.vehicle.audio.AudioOutputRole,
        val channel: Int,
    ) : HostSettingsCommand {
        init { require(channel in com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL..com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL) }
    }

    data object StopAudioChannelSample : HostSettingsCommand

    data object ToggleMicrophoneTest : HostSettingsCommand

    data class ObserveLocationPage(val visible: Boolean) : HostSettingsCommand

    data class ChangeLocation(
        val value: ProjectionLocationSettings,
    ) : HostSettingsCommand

    data class ChangePerformance(
        val value: ProjectionPerformanceSettings,
    ) : HostSettingsCommand

    data class ChangeConnectionPreferences(
        val methodKey: com.geekplay.projection.ConnectionMethodKey,
        val network: ProjectionNetworkSettings,
    ) : HostSettingsCommand {
        init {
            require(methodKey.protocol.value.isNotBlank())
        }
    }

    data class ChangeProtocolSettings(
        val change: ProtocolSettingsChange<*>,
    ) : HostSettingsCommand {
        val protocolId: ProtocolId
            get() = change.key.protocolId
    }

    /**
     * Persists the current draft without closing the settings surface or applying runtime impact.
     *
     * UI experiences with immediate-save semantics send this after a successful edit. [Save]
     * remains the explicit boundary that closes editing and applies accumulated runtime changes.
     */
    data object Persist : HostSettingsCommand

    data object Save : HostSettingsCommand

    data object Cancel : HostSettingsCommand

    /** Leaving a settings page stops any temporary capture or key-learning interaction. */
    data object EndTransientInteraction : HostSettingsCommand
}

sealed interface HostConnectionCommand : HostUiCommand {
    data class SelectProtocol(
        val protocolId: ProtocolId,
    ) : HostConnectionCommand

    data class Start(
        val methodKey: com.geekplay.projection.ConnectionMethodKey,
        val candidateId: String? = null,
    ) : HostConnectionCommand {
        val protocol: ProtocolId
            get() = methodKey.protocol
    }

    data object Disconnect : HostConnectionCommand

    data object OpenConnectionStatus : HostConnectionCommand

    data object ReturnToProjection : HostConnectionCommand

    data class SelectCandidate(
        val methodKey: com.geekplay.projection.ConnectionMethodKey,
        val candidateId: String,
    ) : HostConnectionCommand

    data class RefreshCandidates(
        val methodKey: com.geekplay.projection.ConnectionMethodKey,
    ) : HostConnectionCommand

    /**
     * Repairs the head unit's own projection controller, then reconnects.
     *
     * The host only offers this after a protocol failure that the controller-maintenance backend
     * can explain; hosts without such a backend never emit it.
     */
    data class RepairProjectionController(
        val methodKey: com.geekplay.projection.ConnectionMethodKey,
    ) : HostConnectionCommand
}

/**
 * Opaque command owned by one protocol presentation vertical.
 *
 * Shared host UI only transports this marker. Command variants must be declared by the protocol UI
 * module, so the generic model does not grow a new union branch for every protocol-specific tool.
 */
interface HostProtocolCommand : HostUiCommand {
    val protocolId: ProtocolId
}

sealed interface HostVehicleCommand : HostUiCommand {
    data class SetDaytimeRunningLight(
        val enabled: Boolean,
    ) : HostVehicleCommand

    data class LearnSteeringWheelCommand(
        val command: VehicleInputCommand,
    ) : HostVehicleCommand

    data object ResetSteeringWheelMappings : HostVehicleCommand

    data object CancelSteeringWheelLearning : HostVehicleCommand
}

sealed interface HostMaintenanceCommand : HostUiCommand {
    data object OpenHeadUnitCheck : HostMaintenanceCommand
    data object ExportSessionLog : HostMaintenanceCommand
    data object CheckAppUpdate : HostMaintenanceCommand
    data object DownloadAppUpdate : HostMaintenanceCommand
    data object InstallAppUpdate : HostMaintenanceCommand
    data object OpenLanguageSettings : HostMaintenanceCommand

    data object OpenBluetoothSettings : HostMaintenanceCommand
    data object OpenWifiSettings : HostMaintenanceCommand
    data object OpenHotspotSettings : HostMaintenanceCommand
    data object OpenLocationSettings : HostMaintenanceCommand

    data object OpenApplicationSettings : HostMaintenanceCommand
    data object EnableMicrophone : HostMaintenanceCommand
    data object EnableNotificationControls : HostMaintenanceCommand


    data object RefreshProjectionControllerMaintenance : HostMaintenanceCommand

    data object RepairProjectionController : HostMaintenanceCommand

    data object RestoreOriginalProjectionController : HostMaintenanceCommand

    data object ExitApplication : HostMaintenanceCommand
}

class HostCommandCallbacks(
    val settings: (HostSettingsCommand) -> Unit,
    val connection: (HostConnectionCommand) -> Unit,
    val protocol: (HostProtocolCommand) -> Unit,
    val vehicle: (HostVehicleCommand) -> Unit,
    val maintenance: (HostMaintenanceCommand) -> Unit,
)

/** Boundary from the existing host settings to protocol-independent connection offers. */
fun HostConnectionUiState.evaluateStart(
    capability: HostConnectionCapability,
    candidateId: String?,
): ConnectionStartDecision = ConnectionStartPolicy.evaluate(
    offer = ConnectionOffer(
        key = capability.methodKey,
        initiation = capability.initiation,
        availability =
            if (capability.available) ConnectionAvailability.Available
            else ConnectionAvailability.Unavailable("connection-unavailable"),
        targets = discovery.candidates.asSequence()
            .filter { it.methodKey == capability.methodKey }
            .map { ConnectionTargetId(it.id) }
            .toSet(),
    ),
    selectedTarget = candidateId?.takeIf { it.isNotBlank() }?.let(::ConnectionTargetId),
    resourcesOwned = !connectEnabled,
)
