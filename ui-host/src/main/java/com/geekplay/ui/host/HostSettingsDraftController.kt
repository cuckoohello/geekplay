package com.geekplay.ui.host

import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionLocationSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolSettingsChange

/**
 * Applies one UI pack's settings edits to its local immutable draft before forwarding commands.
 *
 * Persistent ownership remains in the host application's settings controller. This small UI-side
 * reducer exists so every UI pack observes identical immediate draft semantics without duplicating
 * ProductSettings mutation code or introducing a shared visual base class.
 */
class HostSettingsDraftController(
    private val state: () -> HostSettingsUiState,
    private val publish: (HostSettingsUiState) -> Unit,
    private val commands: HostCommandCallbacks,
) {
    fun changeProtocolEnabled(protocol: com.geekplay.projection.ProtocolId, enabled: Boolean) {
        val current = state()
        val projection = current.draft.projection.withProtocolEnabled(protocol, enabled)
        publish(current.copy(draft = current.draft.copy(projection = projection)))
        dispatch(HostSettingsCommand.SetProtocolEnabled(protocol, enabled))
    }

    fun changeConnectionKindEnabled(
        protocol: com.geekplay.projection.ProtocolId,
        kind: com.geekplay.projection.ConnectionMethodKind,
        methods: List<ConnectionMethodKey>,
        enabled: Boolean,
    ) {
        val current = state()
        val projection = current.draft.projection.withMethodsEnabled(methods, enabled)
        publish(current.copy(draft = current.draft.copy(projection = projection)))
        dispatch(
            HostSettingsCommand.SetConnectionKindEnabled(protocol, kind, enabled),
        )
    }

    fun changeHost(value: HostSettings) {
        val current = state()
        publish(current.copy(draft = current.draft.copy(host = value)))
        dispatch(HostSettingsCommand.ChangeHost(value))
    }

    fun changeAudio(value: ProjectionAudioSettings) {
        dispatch(HostSettingsCommand.ChangeAudio(value))
    }

    fun changeLocation(value: ProjectionLocationSettings) {
        val current = state()
        publish(current.copy(draft = current.draft.copy(location = value)))
        dispatch(HostSettingsCommand.ChangeLocation(value))
    }

    fun changePerformance(value: ProjectionPerformanceSettings) {
        val current = state()
        publish(current.copy(draft = current.draft.copy(performance = value)))
        dispatch(HostSettingsCommand.ChangePerformance(value))
    }

    fun changeProtocolSettings(change: ProtocolSettingsChange<*>) {
        val current = state()
        publish(
            current.copy(
                protocolSettings = current.protocolSettings.applying(change),
            ),
        )
        dispatch(HostSettingsCommand.ChangeProtocolSettings(change))
    }

    fun changeConnectionPreferences(
        method: ConnectionMethodKey,
        network: ProjectionNetworkSettings,
    ): Boolean {
        val current = state()
        val rebuildForMode =
            current.draft.networkFor(method).wirelessHotspotMode !=
                network.wirelessHotspotMode
        val projection = current.draft.projection.withMethod(
            protocol = method.protocol,
            method = method.method,
        )
        publish(
            current.copy(
                draft = current.draft.copy(projection = projection)
                    .withNetwork(method, network),
            ),
        )
        dispatch(
            HostSettingsCommand.ChangeConnectionPreferences(method, network),
        )
        return rebuildForMode
    }

    private fun dispatch(command: HostSettingsCommand) {
        commands.settings(command)
        commands.settings(HostSettingsCommand.Persist)
    }
}
