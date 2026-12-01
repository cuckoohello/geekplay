package com.geekplay

import com.geekplay.projection.ProjectionProblem
import com.geekplay.ui.host.HostConnectionStep

internal data class CarLifeConnectionPresentation(
    val stage: String = "",
    /** Coarse host progress for this attempt; null when the protocol reports no step. */
    val step: HostConnectionStep? = null,
    val wirelessNetworkSummary: String = "",
    val requiresAttention: Boolean = false,
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
)

/** Owns the coupled CarLife connection and wireless-network presentation snapshot. */
internal class CarLifeConnectionPresenter {
    var state: CarLifeConnectionPresentation = CarLifeConnectionPresentation()
        private set

    fun updateStage(
        stage: String,
        step: HostConnectionStep? = null,
        requiresAttention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
    ) {
        state = state.copy(
            stage = stage,
            step = step,
            requiresAttention = requiresAttention,
            retryAvailable = retryAvailable,
            problem = problem,
        )
    }

    fun updateWirelessNetworkSummary(summary: String) {
        state = state.copy(wirelessNetworkSummary = summary)
    }

    fun clearWirelessNetworkSummary() {
        if (state.wirelessNetworkSummary.isEmpty()) return
        state = state.copy(wirelessNetworkSummary = "")
    }
}
