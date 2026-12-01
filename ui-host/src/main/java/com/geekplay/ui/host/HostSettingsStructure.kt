package com.geekplay.ui.host

import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.vehicle.input.VehicleInputCommand

data class HostSettingsStructureKey(
    val settingsProtocol: ProtocolId,
    val canEnableMicrophone: Boolean,
    val canEnableNotificationControls: Boolean,
    val protocolEnabledOverrides: Map<ProtocolId, Boolean>,
    val methodEnabledOverrides: Map<ConnectionMethodKey, Boolean>,
    val wirelessHotspotModes: Map<ProtocolId, WirelessHotspotMode>,
    val protocolUiStructureKey: Any,
    val availableHotspotModes: List<WirelessHotspotMode>,
    val daytimeRunningLightSupported: Boolean,
    val headUnitDiagnostics: HostHeadUnitDiagnosticsStructureKey,
    val projectionControllerMaintenance: HostProjectionControllerMaintenanceStructureKey,
    val steeringWheelMappings: Map<Int, VehicleInputCommand>,
    val steeringWheelLearningCommand: VehicleInputCommand?,
    val appVersionName: String,
    val canExitApplication: Boolean,
    val connection: HostConnectionStructureKey,
)

data class HostHeadUnitDiagnosticsStructureKey(
    val supported: Boolean,
    val hasStatus: Boolean,
    val rowLabels: List<String>,
)

data class HostProjectionControllerMaintenanceStructureKey(
    val supported: Boolean,
    val hasStatus: Boolean,
    val rowLabels: List<String>,
    val canRepair: Boolean,
    val canRestoreOriginal: Boolean,
)

data class HostConnectionStructureKey(
    val phase: HostConnectionPhase,
    val activeMethod: ConnectionMethodKey?,
    val hasDetail: Boolean,
    val capabilities: List<HostConnectionCapability>,
    val connectEnabled: Boolean,
    val disconnectEnabled: Boolean,
    val returnToProjectionEnabled: Boolean,
    val discovery: HostConnectionDiscoveryStructureKey,
)

data class HostConnectionDiscoveryStructureKey(
    val candidateIdsByMethod: Map<ConnectionMethodKey, List<String>>,
)

fun HostSettingsUiState.hostSettingsStructureKey(): HostSettingsStructureKey =
    draft.projection.let { projection ->
        HostSettingsStructureKey(
            settingsProtocol = settingsProtocol,
            canEnableMicrophone = canEnableMicrophone,
            canEnableNotificationControls = canEnableNotificationControls,
            protocolEnabledOverrides = projection.protocolEnabledOverrides,
            methodEnabledOverrides = projection.methodEnabledOverrides,
            wirelessHotspotModes =
                connection.capabilities
                    .asSequence()
                    .filter { it.kind == ConnectionMethodKind.WIRELESS }
                    .groupBy(HostConnectionCapability::protocol)
                    .mapNotNull { (protocol, capabilities) ->
                        val configured = projection.methodKeyOrNull(protocol)
                        val method = configured
                            ?.takeIf { key ->
                                capabilities.any { it.methodKey == key }
                            }
                            ?: capabilities.firstOrNull(HostConnectionCapability::available)
                                ?.methodKey
                            ?: capabilities.firstOrNull()?.methodKey
                            ?: return@mapNotNull null
                        protocol to draft.networkFor(method).wirelessHotspotMode
                    }
                    .toMap(),
            protocolUiStructureKey = protocolUiState.structureKey,
            availableHotspotModes = availableHotspotModes,
            daytimeRunningLightSupported = daytimeRunningLight.supported,
            headUnitDiagnostics = HostHeadUnitDiagnosticsStructureKey(
                supported = headUnitDiagnostics.supported,
                hasStatus = headUnitDiagnostics.status.isNotBlank(),
                rowLabels = headUnitDiagnostics.rows.map(HostDiagnosticRow::label),
            ),
            projectionControllerMaintenance =
                HostProjectionControllerMaintenanceStructureKey(
                    supported = projectionControllerMaintenance.supported,
                    hasStatus =
                        projectionControllerMaintenance.status.isNotBlank(),
                    rowLabels =
                        projectionControllerMaintenance.rows.map(
                            HostDiagnosticRow::label,
                        ),
                    canRepair = projectionControllerMaintenance.canRepair,
                    canRestoreOriginal =
                        projectionControllerMaintenance.canRestoreOriginal,
                ),
            steeringWheelMappings = draft.steeringWheel.keyMappings,
            steeringWheelLearningCommand = steeringWheelLearningCommand,
            appVersionName = appVersionName,
            canExitApplication = canExitApplication,
            connection = HostConnectionStructureKey(
                phase = connection.phase,
                activeMethod = connection.activeMethod,
                hasDetail = connection.detail.isNotBlank(),
                capabilities = connection.capabilities,
                connectEnabled = connection.connectEnabled,
                disconnectEnabled = connection.disconnectEnabled,
                returnToProjectionEnabled = connection.returnToProjectionEnabled,
                discovery = HostConnectionDiscoveryStructureKey(
                    candidateIdsByMethod =
                        connection.discovery.candidates
                            .groupBy(HostWirelessProjectionCandidate::methodKey)
                            .mapValues { (_, candidates) ->
                                candidates.map(HostWirelessProjectionCandidate::id)
                            },
                ),
            ),
        )
    }
