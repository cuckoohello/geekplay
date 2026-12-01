package com.geekplay

import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.allowsSettingsChange

internal sealed interface PrepareHostSettingsResult {
    data class Ready(
        val settings: ProductSettings,
    ) : PrepareHostSettingsResult

    data class Rejected(
        val reason: HostSettingsCommandRejection,
    ) : PrepareHostSettingsResult
}

internal enum class HostSettingsCommandRejection {
    EDIT_TRANSACTION_REQUIRED,
    SESSION_LOCKED,
    PROTOCOL_NOT_OFFERED,
    CONNECTION_KIND_NOT_OFFERED,
    METHOD_NOT_OFFERED,
    NETWORK_MODE_UNSUPPORTED,
}

/**
 * Product-owned reducer for protocol connection policy edits.
 *
 * This boundary deliberately does not own connection/session state. It validates settings facts
 * against the composed protocol catalog and returns one immutable product draft. Protocol
 * coordinators only render the result and apply lifecycle impact after Save.
 */
internal class HostSettingsCommandController(
    private val registrations: HostProtocolRegistrationCatalog,
    private val availableNetworkModes: () -> List<WirelessHotspotMode>,
) {
    fun prepare(
        command: HostSettingsCommand.SetProtocolEnabled,
        state: HostConnectionUiState,
        settings: ProductSettings,
        editing: Boolean,
    ): PrepareHostSettingsResult {
        if (!editing) return reject(HostSettingsCommandRejection.EDIT_TRANSACTION_REQUIRED)
        if (!state.allowsSettingsChange(command, settings.host)) return reject(HostSettingsCommandRejection.SESSION_LOCKED)
        if (state.capabilities.none { it.protocol == command.protocolId }) {
            return reject(HostSettingsCommandRejection.PROTOCOL_NOT_OFFERED)
        }
        return ready(
            settings.copy(
                projection = settings.projection.withProtocolEnabled(
                    command.protocolId,
                    command.enabled,
                ),
            ),
        )
    }

    fun prepare(
        command: HostSettingsCommand.SetConnectionKindEnabled,
        state: HostConnectionUiState,
        settings: ProductSettings,
        editing: Boolean,
    ): PrepareHostSettingsResult {
        if (!editing) return reject(HostSettingsCommandRejection.EDIT_TRANSACTION_REQUIRED)
        if (!state.allowsSettingsChange(command, settings.host)) return reject(HostSettingsCommandRejection.SESSION_LOCKED)
        val methods = state.capabilities
            .filter {
                it.protocol == command.protocolId &&
                    it.kind == command.kind
            }
            .map(HostConnectionCapability::methodKey)
        if (methods.isEmpty()) {
            return reject(HostSettingsCommandRejection.CONNECTION_KIND_NOT_OFFERED)
        }
        return ready(
            settings.copy(
                projection = settings.projection.withMethodsEnabled(
                    methods,
                    command.enabled,
                ),
            ),
        )
    }

    fun prepare(
        command: HostSettingsCommand.ChangeConnectionPreferences,
        state: HostConnectionUiState,
        settings: ProductSettings,
        editing: Boolean,
    ): PrepareHostSettingsResult {
        if (!editing) return reject(HostSettingsCommandRejection.EDIT_TRANSACTION_REQUIRED)
        if (!state.allowsSettingsChange(command, settings.host)) return reject(HostSettingsCommandRejection.SESSION_LOCKED)
        val capability = state.capability(command.methodKey)
            ?: return reject(HostSettingsCommandRejection.METHOD_NOT_OFFERED)
        val preferences = registrations.selectMethod(
            method = command.methodKey,
            current = HostConnectionPreferences(
                projection = settings.projection,
                network = command.network,
            ),
            availableHotspotModes = availableNetworkModes(),
        ) ?: return reject(HostSettingsCommandRejection.NETWORK_MODE_UNSUPPORTED)
        return ready(
            settings
                .copy(
                    projection = preferences.projection.copy(
                        selectedProtocol = settings.projection.selectedProtocol,
                    ),
                )
                .withNetwork(command.methodKey, preferences.network),
        )
    }

    private fun ready(settings: ProductSettings): PrepareHostSettingsResult.Ready =
        PrepareHostSettingsResult.Ready(settings)

    private fun reject(reason: HostSettingsCommandRejection):
        PrepareHostSettingsResult.Rejected =
        PrepareHostSettingsResult.Rejected(reason)
}
