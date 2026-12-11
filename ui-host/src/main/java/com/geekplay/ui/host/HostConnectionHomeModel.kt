package com.geekplay.ui.host

import android.content.Context
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionStartDecision
import com.geekplay.configuration.ProjectionSettings

enum class HostConnectionPrimaryAction {
    CONNECT_SELECTED_DEVICE,
    START_HOTSPOT_WAIT,
    REFRESH_DEVICES,
    OPEN_SETUP,
    UNAVAILABLE,
    RETRY,
    REPAIR_CONTROLLER,
    RETURN_TO_PROJECTION,
    WAIT,
}

sealed interface HostConnectionText {
    fun resolve(context: Context): String

    data class Text(
        val value: String,
    ) : HostConnectionText {
        init {
            require(value.isNotBlank())
        }

        override fun resolve(context: Context): String = value
    }

    data class Resource(
        val id: Int,
    ) : HostConnectionText {
        override fun resolve(context: Context): String = context.getString(id)
    }
}

data class HostConnectionHomeModel(
    val methodKey: com.geekplay.projection.ConnectionMethodKey,
    val identityLabel: String,
    val stage: HostConnectionText?,
    val help: HostConnectionText,
    val primaryAction: HostConnectionPrimaryAction,
    val primaryLabelResource: Int,
    val primaryEnabled: Boolean,
    val selectionEnabled: Boolean,
    val usbEnabled: Boolean,
    val usbDescription: String,
    val showDisconnect: Boolean,
    val needsAttention: Boolean,
    val protocolChoices: List<HostProtocolChoice>,
    val candidates: List<HostWirelessProjectionCandidate>,
    val selectedCandidateId: String?,
    val candidateSelectionVisible: Boolean,
    val candidateSelectionEnabled: Boolean,
    val setupAction: HostConnectionSetupAction?,
) {
    val protocol: ProtocolId
        get() = methodKey.protocol
}

object HostConnectionHomeResolver {
    fun preferredMethod(projection: ProjectionSettings, connection: HostConnectionUiState): HostConnectionCapability? {
        val displayMethod = connection.activeMethod ?: connection.failedMethod?.takeIf {
            connection.phase == HostConnectionPhase.FAILED && projection.isProtocolEnabled(it.protocol)
        }
        val protocol = displayMethod?.protocol
            ?: projection.selectedProtocol.takeIf(projection::isProtocolEnabled)
            ?: return null
        val protocolCapabilities =
            connection.capabilities.filter { it.protocol == protocol }
        val configuredMethod = projection.methodKeyOrNull(protocol)
        val configured = configuredMethod?.let(connection::capability)
            ?.takeIf { it.protocol == protocol }
            ?: return null
        val wirelessMethods = protocolCapabilities.filter {
            it.kind == ConnectionMethodKind.WIRELESS
        }
        val wirelessMethod =
            configured.takeIf { it.kind == ConnectionMethodKind.WIRELESS }
                ?: wirelessMethods.firstOrNull(HostConnectionCapability::available)
                ?: wirelessMethods.firstOrNull()
        return displayMethod
            ?.takeIf { it.protocol == protocol }
            ?.let(connection::capability)
            ?: wirelessMethod
            ?: configured
    }

    fun resolve(
        state: HostUiState,
        usbDisabledDescription: String,
    ): HostConnectionHomeModel? {
        val method = preferredMethod(state.projection, state.connection) ?: return null
        val protocol = method.protocol
        val protocolCapabilities = state.connection.capabilities.filter { it.protocol == protocol }
        val kind = method.kind
        val passive = method.initiation == ConnectionInitiation.WAIT_FOR_PHONE
        val waitsForUsb = method.initiation == ConnectionInitiation.USB_ATTACH
        val selectsDevice = method.initiation == ConnectionInitiation.SELECT_DEVICE
        val usbMethods = protocolCapabilities.filter {
            it.kind == ConnectionMethodKind.USB
        }
        val usbEnabled = usbMethods.any(HostConnectionCapability::available)
        val candidates = state.connection.discovery.candidates(method.methodKey)
        val selectedCandidateId = state.connection.selectedCandidateId(method.methodKey)
        val refreshingCandidates =
            state.connection.discovery.isRefreshing(method.methodKey)
        val candidateRefreshFailed =
            state.connection.discovery.hasFailed(method.methodKey)
        val setupRequired =
            state.connection.discovery.requiresSetup(method.methodKey)
        val discoveryUnavailable =
            state.connection.discovery.isUnavailable(method.methodKey)
        val discoveryPermissionRequired = method.methodKey in state.connection.discovery.permissionRequiredMethods
        val discoveryFailureActionable =
            candidateRefreshFailed &&
                state.connection.phase == HostConnectionPhase.IDLE &&
                method.available
        val pendingSetup = state.connection.requiredSetupAction.takeIf { state.connection.phase == HostConnectionPhase.CONNECTING }
        val primaryAction = when {
            state.connection.returnToProjectionEnabled ->
                HostConnectionPrimaryAction.RETURN_TO_PROJECTION
            pendingSetup != null -> HostConnectionPrimaryAction.OPEN_SETUP
            state.connection.repair?.state == HostRepairStageState.RUNNING ->
                HostConnectionPrimaryAction.WAIT
            state.connection.problem?.requiredAction ==
                com.geekplay.projection.RequiredUserAction.REPAIR_PROJECTION_CONTROLLER ->
                HostConnectionPrimaryAction.REPAIR_CONTROLLER
            state.projection.isMethodEnabled(method.methodKey) &&
                (state.connection.problem?.retryable == true || state.connection.retryAvailable) ->
                HostConnectionPrimaryAction.RETRY
            state.connection.phase in setOf(
                HostConnectionPhase.CONNECTING,
                HostConnectionPhase.STOPPING,
            ) ->
                HostConnectionPrimaryAction.WAIT
            !method.available ->
                HostConnectionPrimaryAction.UNAVAILABLE
            selectsDevice && discoveryPermissionRequired -> HostConnectionPrimaryAction.REFRESH_DEVICES
            discoveryUnavailable && state.connection.phase == HostConnectionPhase.IDLE ->
                HostConnectionPrimaryAction.UNAVAILABLE
            waitsForUsb ->
                HostConnectionPrimaryAction.WAIT
            passive ->
                HostConnectionPrimaryAction.START_HOTSPOT_WAIT
            selectsDevice && refreshingCandidates ->
                HostConnectionPrimaryAction.WAIT
            selectsDevice && setupRequired &&
                method.setupAction != null
            ->
                HostConnectionPrimaryAction.OPEN_SETUP
            selectsDevice && candidates.isEmpty() ->
                HostConnectionPrimaryAction.REFRESH_DEVICES
            else -> HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE
        }
        return HostConnectionHomeModel(
            methodKey = method.methodKey,
            identityLabel = method.connectionDisplayName,
            stage = when {
                state.connection.phase != HostConnectionPhase.IDLE -> null
                discoveryPermissionRequired -> HostConnectionText.Resource(R.string.host_ui_action_grant_permission)
                primaryAction == HostConnectionPrimaryAction.UNAVAILABLE ->
                    if (discoveryUnavailable) {
                        HostConnectionText.Resource(
                            R.string.host_ui_wireless_device_unavailable,
                        )
                    } else {
                        method.unavailableReason
                            ?.takeIf(String::isNotBlank)
                            ?.let(HostConnectionText::Text)
                            ?: HostConnectionText.Resource(
                                R.string.host_settings_connection_unavailable,
                            )
                    }
                discoveryFailureActionable ->
                    HostConnectionText.Resource(
                        R.string.host_ui_wireless_device_refresh_failed,
                    )
                waitsForUsb -> HostConnectionText.Resource(R.string.host_ui_connect_with_usb)
                primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES ->
                    HostConnectionText.Resource(R.string.host_ui_no_wireless_devices)
                primaryAction == HostConnectionPrimaryAction.WAIT &&
                    refreshingCandidates ->
                    HostConnectionText.Resource(R.string.host_settings_refreshing_devices)
                primaryAction == HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE &&
                    selectedCandidateId == null ->
                    HostConnectionText.Resource(R.string.host_ui_select_a_device)
                primaryAction == HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE ->
                    HostConnectionText.Resource(R.string.host_ui_selected_device_ready)
                primaryAction == HostConnectionPrimaryAction.START_HOTSPOT_WAIT ->
                    HostConnectionText.Resource(R.string.host_ui_hotspot_ready_to_start)
                else -> null
            },
            help = when {
                pendingSetup == HostConnectionSetupAction.OPEN_WIFI_SETTINGS ->
                    HostConnectionText.Resource(R.string.host_ui_wifi_direct_prerequisite_help)
                pendingSetup == HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS ->
                    HostConnectionText.Resource(R.string.host_ui_manual_hotspot_prerequisite_help)
                pendingSetup == HostConnectionSetupAction.OPEN_LOCATION_SETTINGS ->
                    HostConnectionText.Resource(R.string.host_ui_local_hotspot_location_help)
                state.connection.problem?.requiredAction != null ->
                    HostConnectionText.Resource(state.connectionHelpResource())
                primaryAction == HostConnectionPrimaryAction.UNAVAILABLE &&
                    !discoveryUnavailable
                ->
                    HostConnectionText.Resource(state.connectionHelpResource())
                setupRequired ->
                    HostConnectionText.Resource(R.string.host_ui_action_enable_bluetooth)
                discoveryUnavailable ->
                    HostConnectionText.Resource(
                        R.string.host_ui_wireless_device_unavailable_help,
                    )
                discoveryFailureActionable ->
                    HostConnectionText.Resource(
                        R.string.host_ui_wireless_device_refresh_failed_help,
                    )
                primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES ->
                    HostConnectionText.Resource(R.string.host_ui_refresh_devices_help)
                primaryAction in setOf(
                    HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
                    HostConnectionPrimaryAction.START_HOTSPOT_WAIT,
                    HostConnectionPrimaryAction.WAIT,
                ) ->
                    HostConnectionText.Text(method.connectionHelp)
                else -> HostConnectionText.Resource(state.connectionHelpResource())
            },
            primaryAction = primaryAction,
            primaryLabelResource = when (primaryAction) {
                HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE ->
                    R.string.host_ui_connect_now
                HostConnectionPrimaryAction.START_HOTSPOT_WAIT ->
                    R.string.host_ui_start_hotspot_wait
                HostConnectionPrimaryAction.REFRESH_DEVICES ->
                    if (discoveryPermissionRequired) R.string.host_ui_grant_permission
                    else R.string.host_settings_refresh_devices
                HostConnectionPrimaryAction.OPEN_SETUP -> when (pendingSetup) {
                    HostConnectionSetupAction.OPEN_WIFI_SETTINGS -> R.string.host_ui_open_wifi_settings
                    HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS -> R.string.host_ui_open_hotspot_settings
                    HostConnectionSetupAction.OPEN_LOCATION_SETTINGS -> R.string.host_ui_open_location_settings
                    else -> R.string.host_settings_open_bluetooth
                }
                HostConnectionPrimaryAction.UNAVAILABLE ->
                    R.string.host_settings_connection_unavailable
                HostConnectionPrimaryAction.RETRY -> R.string.host_ui_retry_connection
                HostConnectionPrimaryAction.REPAIR_CONTROLLER ->
                    R.string.host_ui_repair_controller
                HostConnectionPrimaryAction.RETURN_TO_PROJECTION ->
                    R.string.host_ui_return_to_projection
                HostConnectionPrimaryAction.WAIT -> when {
                    waitsForUsb -> R.string.host_ui_waiting_for_usb
                    passive && kind == ConnectionMethodKind.WIRELESS &&
                        state.connection.phase == HostConnectionPhase.CONNECTING
                    -> R.string.host_ui_waiting_for_phone
                    else -> R.string.host_ui_connecting
                }
            },
            primaryEnabled = when (primaryAction) {
                HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
                HostConnectionPrimaryAction.START_HOTSPOT_WAIT ->
                    state.connection.evaluateStart(method, selectedCandidateId) is
                        ConnectionStartDecision.Ready
                HostConnectionPrimaryAction.REFRESH_DEVICES -> state.connection.connectEnabled
                HostConnectionPrimaryAction.OPEN_SETUP -> pendingSetup != null || state.connection.connectEnabled
                HostConnectionPrimaryAction.UNAVAILABLE -> false
                HostConnectionPrimaryAction.RETRY -> true
                HostConnectionPrimaryAction.REPAIR_CONTROLLER -> true
                HostConnectionPrimaryAction.RETURN_TO_PROJECTION -> true
                HostConnectionPrimaryAction.WAIT -> false
            },
            selectionEnabled = state.connection.connectEnabled,
            usbEnabled = usbEnabled,
            usbDescription =
                if (usbEnabled) {
                    usbMethods.first(HostConnectionCapability::available)
                        .connectionHelp
                } else {
                    usbDisabledDescription
                },
            showDisconnect = state.connection.disconnectEnabled ||
                state.connection.phase == HostConnectionPhase.FAILED,
            needsAttention =
                state.connection.phase == HostConnectionPhase.FAILED ||
                    state.connection.problem != null ||
                    discoveryFailureActionable,
            protocolChoices = state.protocolChoices.filter {
                state.projection.isProtocolEnabled(it.protocol)
            },
            candidates = candidates,
            selectedCandidateId = selectedCandidateId.takeUnless { passive },
            candidateSelectionVisible = selectsDevice && candidates.isNotEmpty(),
            candidateSelectionEnabled =
                state.connection.connectEnabled &&
                    selectsDevice &&
                    candidates.size > 1,
            setupAction = pendingSetup ?: method.setupAction,
        )
    }

}
