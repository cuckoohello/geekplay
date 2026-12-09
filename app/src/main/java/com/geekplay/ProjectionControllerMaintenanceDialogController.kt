package com.geekplay

import android.app.AlertDialog
import android.content.Context
import java.io.Closeable

/**
 * Owns the product-wide controller-maintenance dialogs.
 *
 * The confirmation dialogs cover both direct replacement and original restore; after the user
 * confirms, a non-cancelable progress dialog follows the maintenance state until it settles.
 * Eligibility remains enforced by [ProjectionControllerMaintenanceCoordinator] both before the
 * dialog and again when the user confirms.
 */
internal class ProjectionControllerMaintenanceDialogController(
    private val context: Context,
    private val settingsSupport: HostSettingsSupportController,
) : Closeable {
    private var dialog: AlertDialog? = null
    private var progressDialog: AlertDialog? = null
    private var progressObserver: Closeable? = null

    fun show(onUnavailable: () -> Unit = {}) {
        if (!settingsSupport.canRestoreOriginalProjectionController()) {
            onUnavailable()
            return
        }
        if (dialog?.isShowing == true || progressDialog?.isShowing == true) return
        val next = AlertDialog.Builder(context)
            .setTitle(R.string.projection_controller_restore_confirm_title)
            .setMessage(R.string.projection_controller_restore_confirm_message)
            .setPositiveButton(R.string.projection_controller_restore_confirm_action) { _, _ ->
                if (settingsSupport.restoreOriginalProjectionController()) {
                    showProgress(R.string.projection_controller_restore_progress_title)
                } else {
                    onUnavailable()
                }
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .create()
        next.setOnDismissListener {
            if (dialog === next) dialog = null
        }
        dialog = next
        next.show()
    }

    fun showRepair(onUnavailable: () -> Unit = {}) {
        if (!settingsSupport.canReplaceProjectionController()) {
            onUnavailable()
            return
        }
        if (dialog?.isShowing == true || progressDialog?.isShowing == true) return
        val next = AlertDialog.Builder(context)
            .setTitle(R.string.projection_controller_repair_confirm_title)
            .setMessage(R.string.projection_controller_repair_confirm_message)
            .setPositiveButton(R.string.projection_controller_repair_confirm_action) { _, _ ->
                if (settingsSupport.replaceProjectionControllerDirectly()) {
                    showProgress(R.string.projection_controller_repair_progress_title)
                } else {
                    onUnavailable()
                }
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .create()
        next.setOnDismissListener {
            if (dialog === next) dialog = null
        }
        dialog = next
        next.show()
    }

    private fun showProgress(titleRes: Int) {
        closeProgress()
        val next = AlertDialog.Builder(context)
            .setTitle(titleRes)
            .setMessage(R.string.projection_controller_progress_waiting)
            .setPositiveButton(R.string.projection_controller_progress_close, null)
            .setCancelable(false)
            .create()
        next.setOnDismissListener {
            if (progressDialog === next) {
                progressDialog = null
                progressObserver?.close()
                progressObserver = null
            }
        }
        progressDialog = next
        next.show()
        next.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
        progressObserver = settingsSupport.observe {
            val maintenance = settingsSupport.uiState().projectionControllerMaintenance
            next.setMessage(progressMessage(maintenance))
            if (!maintenance.loading) {
                next.setCancelable(true)
                next.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
            }
        }
    }

    /** The dialog title names the operation, so the body carries only the current stage. */
    private fun progressMessage(
        maintenance: com.geekplay.ui.host.HostProjectionControllerMaintenanceUiState,
    ): String {
        if (!maintenance.loading) return maintenance.status
        return listOf(
            maintenance.progressLabel.ifBlank { maintenance.status },
            context.getString(R.string.projection_controller_progress_waiting),
        ).filter(String::isNotBlank).joinToString("\n\n")
    }

    private fun closeProgress() {
        progressObserver?.close()
        progressObserver = null
        progressDialog?.dismiss()
        progressDialog = null
    }

    override fun close() {
        dialog?.dismiss()
        dialog = null
        closeProgress()
    }
}
