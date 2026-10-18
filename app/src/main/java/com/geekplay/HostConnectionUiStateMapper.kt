package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionProblem
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionDiscoveryUiState
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.projection.ConnectionInitiation

internal data class HostConnectionRuntimeSnapshot(
    val method: ConnectionMethodKey,
    val applicationPhase: ProjectionPhase,
    val hasSession: Boolean,
    val screenStreamActive: Boolean,
    val stopInProgress: Boolean,
    val requiresAttention: Boolean,
    val status: String,
    val detail: String = "",
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
    val capabilities: List<HostConnectionCapability>,
    val discovery: HostConnectionDiscoveryUiState = HostConnectionDiscoveryUiState(),
)

internal fun HostConnectionRuntimeSnapshot.toUiState(): HostConnectionUiState {
    val runtimeOwned = hasSession ||
        applicationPhase == ProjectionPhase.RUNNING ||
        applicationPhase == ProjectionPhase.STOPPING ||
        applicationPhase == ProjectionPhase.RECOVERING
    val phase = when {
        stopInProgress || applicationPhase == ProjectionPhase.STOPPING ->
            HostConnectionPhase.STOPPING
        screenStreamActive ->
            HostConnectionPhase.CONNECTED
        runtimeOwned ->
            HostConnectionPhase.CONNECTING
        requiresAttention ->
            HostConnectionPhase.FAILED
        else ->
            HostConnectionPhase.IDLE
    }
    return HostConnectionUiState(
        phase = phase,
        activeMethod = method.takeIf { runtimeOwned },
        status = status,
        detail = detail,
        retryAvailable = retryAvailable,
        problem = problem,
        capabilities = capabilities,
        connectEnabled = !runtimeOwned && !stopInProgress,
        disconnectEnabled = runtimeOwned && !stopInProgress,
        returnToProjectionEnabled = screenStreamActive && !stopInProgress,
        discovery = discovery,
    )
}
