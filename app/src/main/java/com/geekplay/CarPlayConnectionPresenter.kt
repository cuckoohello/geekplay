package com.geekplay

import com.geekplay.projection.ProjectionProblem
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostConnectionStep

internal data class CarPlayConnectionPresentation(
    val stage: String = "",
    /** Coarse host progress for this attempt; null when the protocol reports no step. */
    val step: HostConnectionStep? = null,
    val requiresAttention: Boolean = false,
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
    val requiredSetupAction: HostConnectionSetupAction? = null,
)

/**
 * Owns the coupled CarPlay connection-presentation facts.
 *
 * Runtime/session ownership stays in the session controller. This state owner only guarantees that
 * stage, attention, retry and problem change as one snapshot.
 */
internal class CarPlayConnectionPresenter(
    private val onChanged: () -> Unit,
) {
    var state: CarPlayConnectionPresentation = CarPlayConnectionPresentation()
        private set

    fun update(
        stage: String,
        step: HostConnectionStep? = null,
        requiresAttention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
        requiredSetupAction: HostConnectionSetupAction? = null,
    ) {
        state = CarPlayConnectionPresentation(
            stage = stage,
            step = step,
            requiresAttention = requiresAttention,
            retryAvailable = retryAvailable,
            problem = problem,
            requiredSetupAction = requiredSetupAction,
        )
        onChanged()
    }
}
