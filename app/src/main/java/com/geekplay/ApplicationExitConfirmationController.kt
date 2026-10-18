package com.geekplay

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import java.io.Closeable

/**
 * Owns the destructive application-exit confirmation dialog and its Android lifetime.
 *
 * The caller still owns session teardown and process termination. Keeping those operations outside
 * this controller prevents a UI lifetime helper from becoming a second host lifecycle owner.
 */
internal class ApplicationExitConfirmationController(
    private val context: Context,
    private val canShow: () -> Boolean,
    private val onConfirm: () -> Unit,
) : Closeable {
    private var dialog: AlertDialog? = null

    fun show() {
        if (!canShow() || dialog?.isShowing == true) return
        val next = AlertDialog.Builder(context)
            .setTitle(R.string.exit_application_confirm_title)
            .setMessage(R.string.exit_application_confirm_message)
            .setNegativeButton(R.string.exit_application_keep_running, null)
            .setPositiveButton(R.string.exit_application_confirm_action) { _, _ ->
                onConfirm()
            }
            .create()
        next.setOnShowListener {
            next.getButton(AlertDialog.BUTTON_POSITIVE)
                .setTextColor(Color.rgb(190, 45, 45))
        }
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
