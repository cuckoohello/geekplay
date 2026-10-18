package com.geekplay

import android.app.AlertDialog
import android.content.Context
import java.io.Closeable

/**
 * Owns confirmation for the product-wide destructive controller-restore operation.
 *
 * Eligibility remains enforced by [ProjectionControllerMaintenanceCoordinator] both before the
 * dialog and again when the user confirms.
 */
internal class ProjectionControllerRestoreConfirmationController(
    private val context: Context,
    private val settingsSupport: HostSettingsSupportController,
    private val onUnavailable: () -> Unit,
) : Closeable {
    private var dialog: AlertDialog? = null

    fun show() {
        if (!settingsSupport.canRestoreOriginalProjectionController()) {
            onUnavailable()
            return
        }
        if (dialog?.isShowing == true) return
        val next = AlertDialog.Builder(context)
            .setTitle(R.string.projection_controller_restore_confirm_title)
            .setMessage(R.string.projection_controller_restore_confirm_message)
            .setPositiveButton(R.string.projection_controller_restore_confirm_action) { _, _ ->
                settingsSupport.restoreOriginalProjectionController()
            }
            .setNegativeButton(R.string.settings_cancel, null)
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
