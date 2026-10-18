package com.geekplay

import android.app.AlertDialog
import android.content.Context
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.ProjectionRecoveryState
import java.io.Closeable

/**
 * Owns the one product-wide projection-controller recovery confirmation dialog.
 *
 * Protocol coordinators supply localized copy and typed confirm/decline callbacks. The controller
 * owns duplicate suppression and dialog lifetime only; it does not mutate recovery state itself.
 */
internal class ProjectionRecoveryConfirmationController(
    private val context: Context,
    private val titleResource: Int,
    private val messageResource: Int,
    private val confirmActionResource: Int,
    private val cancelActionResource: Int,
    private val onConfirm: (ProjectionRecoveryCaseId) -> Unit,
    private val onDecline: (ProjectionRecoveryCaseId) -> Unit,
) : Closeable {
    private var promptedCase: ProjectionRecoveryCaseId? = null
    private var dialog: AlertDialog? = null

    fun show(state: ProjectionRecoveryState.AwaitConfirmation) {
        if (promptedCase == state.caseId || dialog?.isShowing == true) return
        promptedCase = state.caseId
        val next = AlertDialog.Builder(context)
            .setTitle(titleResource)
            .setMessage(messageResource)
            .setPositiveButton(confirmActionResource) { _, _ ->
                onConfirm(state.caseId)
            }
            .setNegativeButton(cancelActionResource) { _, _ ->
                onDecline(state.caseId)
            }
            .setOnCancelListener {
                onDecline(state.caseId)
            }
            .create()
        next.setOnDismissListener {
            if (dialog === next) dialog = null
        }
        dialog = next
        next.show()
    }

    override fun close() {
        dialog?.dismiss()
        dialog = null
    }
}
