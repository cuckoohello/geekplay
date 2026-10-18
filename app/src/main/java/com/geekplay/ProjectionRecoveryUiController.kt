package com.geekplay

import android.content.Context
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionRecoveryObserver
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.sourceMethodOrNull
import java.io.Closeable

/**
 * Owns recovery-state observation and confirmation UI for one mounted protocol coordinator.
 *
 * The application remains the recovery and projection-resource owner. Protocol coordinators retain
 * reconnect eligibility, request construction and session attachment; this controller only turns
 * application recovery states into protocol-local UI callbacks and owns their Android lifetime.
 */
internal class ProjectionRecoveryUiController(
    context: Context,
    private val acceptsMethod: (ConnectionMethodKey) -> Boolean,
    private val application: ProjectionApplication,
    warningTimeoutMillis: Long,
    confirmationTitleResource: Int,
    confirmationMessageResource: Int,
    confirmationActionResource: Int,
    confirmationCancelResource: Int,
    stoppingMessageResource: Int,
    reconnectingMessageResource: Int,
    private val postToUi: (() -> Unit) -> Unit,
    private val canPresent: () -> Boolean,
    private val onStage: (message: String, requiresAttention: Boolean) -> Unit,
    private val onReconnect: (ProjectionRecoveryState.Reconnect?) -> Unit,
) : Closeable {
    private val presenter = ProjectionRecoveryPresenter(context) { role ->
        context.getString(
            when (role) {
                ProjectionRecoveryStageRole.PREPARING ->
                    R.string.projection_recovery_preparing
                ProjectionRecoveryStageRole.STOPPING ->
                    stoppingMessageResource
                ProjectionRecoveryStageRole.TESTING ->
                    R.string.projection_recovery_testing
                ProjectionRecoveryStageRole.INSTALLING ->
                    R.string.projection_recovery_installing
                ProjectionRecoveryStageRole.REBOOTING ->
                    R.string.projection_recovery_rebooting
                ProjectionRecoveryStageRole.RECONNECTING ->
                    reconnectingMessageResource
            },
        )
    }
    private val confirmationController =
        ProjectionRecoveryConfirmationController(
            context = context,
            titleResource = confirmationTitleResource,
            messageResource = confirmationMessageResource,
            confirmActionResource = confirmationActionResource,
            cancelActionResource = confirmationCancelResource,
            onConfirm = { caseId ->
                application.confirmRecovery(
                    caseId = caseId,
                    warningTimeoutMillis = warningTimeoutMillis,
                )
            },
            onDecline = application::declineRecovery,
        )

    private var observation: Closeable? = null
    private var closed = false

    fun start() {
        check(!closed) { "Recovery UI controller is closed" }
        if (observation != null) return
        observation = application.observeRecovery(
            ProjectionRecoveryObserver(::onRecoveryStateChanged),
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        observation?.close()
        observation = null
        confirmationController.close()
    }

    private fun onRecoveryStateChanged(state: ProjectionRecoveryState) {
        postToUi {
            if (closed || !canPresent()) return@postToUi
            val sourceMethod = state.sourceMethodOrNull()
            if (sourceMethod != null && !acceptsMethod(sourceMethod)) return@postToUi
            when (val presentation = presenter.present(state)) {
                ProjectionRecoveryPresentation.Ignore -> Unit
                is ProjectionRecoveryPresentation.Stage ->
                    onStage(presentation.message, false)
                is ProjectionRecoveryPresentation.Confirm ->
                    confirmationController.show(presentation.state)
                is ProjectionRecoveryPresentation.Reconnect -> {
                    onStage(presentation.message, false)
                    onReconnect(presentation.state)
                }
                is ProjectionRecoveryPresentation.Failed ->
                    onStage(presentation.message, true)
            }
        }
    }
}
