package com.geekplay

import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ConnectionTargetSelectionResult
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionStartDecision
import com.geekplay.projection.ConnectionStartRejection
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.evaluateStart

sealed interface PrepareHostConnectionResult {
    data class Ready(
        val capability: HostConnectionCapability,
        val settings: ProductSettings,
    ) : PrepareHostConnectionResult

    data class Rejected(
        val reason: HostConnectionCommandRejection,
    ) : PrepareHostConnectionResult
}

internal sealed interface HostConnectionDestinationDecision {
    data object Stay : HostConnectionDestinationDecision

    data class Switch(
        val target: ProjectionLaunchTarget,
    ) : HostConnectionDestinationDecision

    data class Unavailable(
        val protocolId: com.geekplay.projection.ProtocolId,
    ) : HostConnectionDestinationDecision
}

enum class HostConnectionCommandRejection {
    METHOD_NOT_OFFERED,
    RESOURCES_OWNED,
    UNAVAILABLE,
    DEVICE_REQUIRED,
    DEVICE_NOT_OFFERED,
    USB_ATTACH_REQUIRED,
    SELECTION_PERSISTENCE_FAILED,
}

/**
 * Application presentation command boundary shared by every Android host presentation.
 *
 * No caller is allowed to update local protocol/method state before this controller returns
 * [PrepareHostConnectionResult.Ready].
 */
internal class HostConnectionCommandController(
    private val discovery: ConnectionDiscoveryController,
    private val registrations: HostProtocolRegistrationCatalog,
    private val availableNetworkModes: () -> List<WirelessHotspotMode>,
) {
    fun prepareProtocolSelection(
        protocolId: com.geekplay.projection.ProtocolId,
        state: HostConnectionUiState,
        settings: ProductSettings,
    ): PrepareHostConnectionResult {
        val offered = state.capabilities.filter { it.protocol == protocolId }
        val capability = offered.firstOrNull(HostConnectionCapability::available)
            ?: offered.firstOrNull()
            ?: return reject(HostConnectionCommandRejection.METHOD_NOT_OFFERED)
        if (!state.connectEnabled) {
            return reject(HostConnectionCommandRejection.RESOURCES_OWNED)
        }
        if (offered.none(HostConnectionCapability::available)) {
            return reject(HostConnectionCommandRejection.UNAVAILABLE)
        }
        return PrepareHostConnectionResult.Ready(
            capability = capability,
            settings = settings.copy(
                projection = settings.projection.withProtocol(protocolId),
            ),
        )
    }

    fun resolveDestination(
        currentProtocol: com.geekplay.projection.ProtocolId,
        activeMethod: com.geekplay.projection.ConnectionMethodKey?,
        projection: ProjectionSettings,
        trigger: ProjectionLaunchTrigger,
    ): HostConnectionDestinationDecision {
        val destination = projection.selectedProtocol
        val target = registrations.launchTarget(destination, projection, trigger)
            ?: return HostConnectionDestinationDecision.Unavailable(destination)
        if (
            destination == currentProtocol &&
            (activeMethod == null || activeMethod == target.methodKey)
        ) {
            return HostConnectionDestinationDecision.Stay
        }
        return HostConnectionDestinationDecision.Switch(target)
    }

    fun prepareStart(
        intent: HostConnectionCommand.Start,
        state: HostConnectionUiState,
        settings: ProductSettings,
    ): PrepareHostConnectionResult {
        val capability = state.capability(intent.methodKey)
            ?: return reject(HostConnectionCommandRejection.METHOD_NOT_OFFERED)
        val decision = state.evaluateStart(capability, intent.candidateId)
        if (decision is ConnectionStartDecision.Rejected) {
            return reject(decision.reason.toCommandRejection())
        }
        val prepared = preparePreferences(capability, settings)
        if (prepared !is PrepareHostConnectionResult.Ready) return prepared
        if (capability.initiation == ConnectionInitiation.SELECT_DEVICE) {
            val target = intent.candidateId?.let(::ConnectionTargetId)
                ?: return reject(HostConnectionCommandRejection.DEVICE_REQUIRED)
            when (discovery.select(capability.methodKey, target)) {
                ConnectionTargetSelectionResult.SELECTED -> Unit
                ConnectionTargetSelectionResult.TARGET_NOT_OFFERED ->
                    return reject(HostConnectionCommandRejection.DEVICE_NOT_OFFERED)
                ConnectionTargetSelectionResult.METHOD_NOT_REGISTERED ->
                    return reject(HostConnectionCommandRejection.METHOD_NOT_OFFERED)
                ConnectionTargetSelectionResult.PERSISTENCE_FAILED ->
                    return reject(
                        HostConnectionCommandRejection.SELECTION_PERSISTENCE_FAILED,
                    )
            }
        }
        return prepared
    }

    private fun preparePreferences(
        capability: HostConnectionCapability,
        settings: ProductSettings,
    ): PrepareHostConnectionResult {
        val preferences = registrations.selectMethod(
            method = capability.methodKey,
            current = HostConnectionPreferences(
                projection = settings.projection,
                network = settings.networkFor(capability.methodKey),
            ),
            availableHotspotModes = availableNetworkModes(),
        ) ?: return reject(HostConnectionCommandRejection.METHOD_NOT_OFFERED)
        return PrepareHostConnectionResult.Ready(
            capability = capability,
            settings = settings
                .copy(projection = preferences.projection)
                .withNetwork(capability.methodKey, preferences.network),
        )
    }

    private fun reject(
        reason: HostConnectionCommandRejection,
    ) = PrepareHostConnectionResult.Rejected(reason)
}

private fun ConnectionStartRejection.toCommandRejection(): HostConnectionCommandRejection =
    when (this) {
        ConnectionStartRejection.RESOURCES_OWNED ->
            HostConnectionCommandRejection.RESOURCES_OWNED
        ConnectionStartRejection.UNAVAILABLE ->
            HostConnectionCommandRejection.UNAVAILABLE
        ConnectionStartRejection.DEVICE_REQUIRED ->
            HostConnectionCommandRejection.DEVICE_REQUIRED
        ConnectionStartRejection.DEVICE_NOT_OFFERED ->
            HostConnectionCommandRejection.DEVICE_NOT_OFFERED
        ConnectionStartRejection.USB_ATTACH_REQUIRED ->
            HostConnectionCommandRejection.USB_ATTACH_REQUIRED
    }
