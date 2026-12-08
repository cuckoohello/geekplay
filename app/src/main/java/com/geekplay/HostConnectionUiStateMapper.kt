package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionDiscoveryUiState
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostConnectionStep
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.projection.ConnectionInitiation

/**
 * Protocol-owned facts needed to present one connection session.
 *
 * Product-wide capabilities and discovery results deliberately stay out of this snapshot. They
 * are injected by [HostStore], which owns those sources across every protocol vertical.
 */
internal data class HostProtocolConnectionSnapshot(
    val method: ConnectionMethodKey,
    val applicationPhase: ProjectionPhase,
    val hasSession: Boolean,
    val screenStreamActive: Boolean,
    val stopInProgress: Boolean,
    val requiresAttention: Boolean,
    val status: String,
    val startPending: Boolean = false,
    val step: HostConnectionStep? = null,
    val detail: String = "",
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
    val requiredSetupAction: HostConnectionSetupAction? = null,
    val videoStartupFailed: Boolean = false,
    val repair: com.geekplay.ui.host.HostRepairProgressUiState? = null,
)

internal fun HostProtocolConnectionSnapshot.toUiState(
    capabilities: List<HostConnectionCapability>,
    discovery: HostConnectionDiscoveryUiState,
): HostConnectionUiState {
    val runtimeOwned = hasSession || (startPending && !requiresAttention) ||
        applicationPhase == ProjectionPhase.RUNNING ||
        applicationPhase == ProjectionPhase.STOPPING ||
        applicationPhase == ProjectionPhase.RECOVERING
    val phase = when {
        stopInProgress || applicationPhase == ProjectionPhase.STOPPING ->
            HostConnectionPhase.STOPPING
        videoStartupFailed && requiresAttention -> HostConnectionPhase.FAILED
        screenStreamActive ->
            HostConnectionPhase.CONNECTED
        requiresAttention && retryAvailable && problem?.category == ProjectionProblemCategory.NETWORK &&
            applicationPhase != ProjectionPhase.RECOVERING ->
            HostConnectionPhase.FAILED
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
        failedMethod = method.takeIf { phase == HostConnectionPhase.FAILED },
        status = status,
        step = step,
        detail = detail,
        retryAvailable = retryAvailable,
        problem = problem,
        capabilities = capabilities,
        connectEnabled = !runtimeOwned && !stopInProgress,
        disconnectEnabled = runtimeOwned && !stopInProgress,
        returnToProjectionEnabled = screenStreamActive && !stopInProgress,
        discovery = discovery,
        requiredSetupAction = requiredSetupAction.takeIf { phase == HostConnectionPhase.CONNECTING },
        repair = repair,
    )
}
