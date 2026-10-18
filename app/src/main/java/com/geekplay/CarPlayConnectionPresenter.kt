package com.geekplay

import com.geekplay.projection.ProjectionProblem

internal data class CarPlayConnectionPresentation(
    val stage: String = "",
    val requiresAttention: Boolean = false,
    val retryAvailable: Boolean = false,
    val problem: ProjectionProblem? = null,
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
        requiresAttention: Boolean = false,
        retryAvailable: Boolean = false,
        problem: ProjectionProblem? = null,
    ) {
        state = CarPlayConnectionPresentation(
            stage = stage,
            requiresAttention = requiresAttention,
            retryAvailable = retryAvailable,
            problem = problem,
        )
        onChanged()
    }
}
