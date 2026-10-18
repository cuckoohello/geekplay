package com.geekplay

import android.content.Context
import com.geekplay.recovery.ProjectionRecoveryState

internal enum class ProjectionRecoveryStageRole {
    PREPARING,
    STOPPING,
    TESTING,
    INSTALLING,
    REBOOTING,
    RECONNECTING,
}

internal sealed interface ProjectionRecoveryPresentation {
    data object Ignore : ProjectionRecoveryPresentation

    data class Stage(
        val message: String,
    ) : ProjectionRecoveryPresentation

    data class Confirm(
        val state: ProjectionRecoveryState.AwaitConfirmation,
    ) : ProjectionRecoveryPresentation

    data class Failed(
        val message: String,
    ) : ProjectionRecoveryPresentation

    data class Reconnect(
        val message: String,
        val state: ProjectionRecoveryState.Reconnect?,
    ) : ProjectionRecoveryPresentation
}

/**
 * Product-wide projection-controller recovery presentation.
 *
 * Recovery phases have identical user semantics for every projection protocol. Protocols provide
 * only their localized stopping/reconnecting copy; confirmation handling and actual reconnect
 * commands remain in their coordinators.
 */
internal class ProjectionRecoveryPresenter(
    private val context: Context,
    private val stageMessage: (ProjectionRecoveryStageRole) -> String,
) {
    fun present(state: ProjectionRecoveryState): ProjectionRecoveryPresentation =
        when (state) {
            ProjectionRecoveryState.Idle,
            is ProjectionRecoveryState.Ineligible,
            is ProjectionRecoveryState.Classifying,
            is ProjectionRecoveryState.Complete,
            -> ProjectionRecoveryPresentation.Ignore
            is ProjectionRecoveryState.Preflight ->
                stage(ProjectionRecoveryStageRole.PREPARING)
            is ProjectionRecoveryState.AwaitConfirmation ->
                ProjectionRecoveryPresentation.Confirm(state)
            is ProjectionRecoveryState.StoppingProjection ->
                stage(ProjectionRecoveryStageRole.STOPPING)
            is ProjectionRecoveryState.TemporaryTest ->
                stage(ProjectionRecoveryStageRole.TESTING)
            is ProjectionRecoveryState.Handoff,
            is ProjectionRecoveryState.Install,
            -> stage(ProjectionRecoveryStageRole.INSTALLING)
            is ProjectionRecoveryState.RebootPending ->
                stage(ProjectionRecoveryStageRole.REBOOTING)
            is ProjectionRecoveryState.Resume ->
                ProjectionRecoveryPresentation.Reconnect(
                    message = stageMessage(ProjectionRecoveryStageRole.RECONNECTING),
                    state = null,
                )
            is ProjectionRecoveryState.Reconnect ->
                ProjectionRecoveryPresentation.Reconnect(
                    message = stageMessage(ProjectionRecoveryStageRole.RECONNECTING),
                    state = state,
                )
            is ProjectionRecoveryState.Rollback ->
                failure(state.failure.detail)
            is ProjectionRecoveryState.Failed ->
                failure(state.failure.detail)
        }

    private fun stage(role: ProjectionRecoveryStageRole): ProjectionRecoveryPresentation.Stage =
        ProjectionRecoveryPresentation.Stage(stageMessage(role))

    private fun failure(detail: String): ProjectionRecoveryPresentation.Failed =
        ProjectionRecoveryPresentation.Failed(
            context.getString(R.string.projection_recovery_failed, detail),
        )
}
