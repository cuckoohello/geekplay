package com.geekplay.ui.host

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

const val HOST_UPDATE_SETTINGS_TAG = "host-update-settings"

/** Binds update progress in place, without rebuilding the settings workspace or its controls. */
class HostAppUpdateSettingsView(
    context: Context,
    private val controls: HostSettingsControls,
    private val commands: HostCommandCallbacks,
) : LinearLayout(context) {
    private var latest: HostSettingsUiState? = null
    private val versionRow = controls.status(context.getString(R.string.host_update_current_version), "") as LinearLayout
    private val autoRow = controls.toggle(
        context.getString(R.string.host_update_automatic), context.getString(R.string.host_update_automatic_note), true,
    ) { enabled ->
        commands.settings(HostSettingsCommand.ChangeAutomaticUpdateCheck(enabled))
        commands.settings(HostSettingsCommand.Persist)
    } as LinearLayout
    private val checkButton = controls.action(context.getString(R.string.host_update_check)) {
        commands.maintenance(HostMaintenanceCommand.CheckAppUpdate)
    }
    private val checkRow = controls.settingRow(
        context.getString(R.string.host_update_check), checkButton, context.getString(R.string.host_update_not_checked),
        controlWidthDp = (160 * controls.metrics.scale).roundToInt(),
    )
    private val checkStatus = (checkRow.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
    private val failureDetail = controls.text("", controls.metrics.noteSizeSp, controls.palette.warning)
    private val releasePanel = LinearLayout(context).apply { orientation = VERTICAL }
    private val releaseTitle = controls.text("", controls.metrics.sectionTitleSizeSp, controls.palette.accent, bold = true)
    private val releaseMeta = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText)
    private val notes = controls.text("", controls.metrics.titleSizeSp, controls.palette.secondaryText)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
    private val installNote = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText)
    private val action = controls.action(context.getString(R.string.host_update_download), primary = true) {
        val status = latest?.appUpdate?.status ?: return@action
        commands.maintenance(if (status in setOf(HostAppUpdateStatus.READY_TO_INSTALL, HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED)) {
            HostMaintenanceCommand.InstallAppUpdate
        } else HostMaintenanceCommand.DownloadAppUpdate)
    }

    init {
        orientation = VERTICAL
        tag = HOST_UPDATE_SETTINGS_TAG
        addView(versionRow)
        addView(autoRow)
        addView(checkRow)
        addView(failureDetail, fullWidth(top = 8))
        releasePanel.addView(releaseTitle, fullWidth())
        releasePanel.addView(releaseMeta, fullWidth(top = 8))
        releasePanel.addView(notes, fullWidth(top = 16))
        releasePanel.addView(progress, fullWidth(top = 16).apply { height = context.dp(12) })
        releasePanel.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(action, LayoutParams(context.dp((160 * controls.metrics.scale).roundToInt()), -2))
            addView(installNote, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(16) })
        }, fullWidth(top = 20))
        addView(releasePanel, fullWidth(top = 20))
    }

    fun render(state: HostSettingsUiState) {
        latest = state
        val update = state.appUpdate
        (versionRow.getChildAt(1) as TextView).text = state.appVersionName
        (autoRow.getChildAt(1) as Switch).let { toggle ->
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = state.draft.host.automaticUpdateCheckEnabled
            toggle.setOnCheckedChangeListener { _, enabled ->
                commands.settings(HostSettingsCommand.ChangeAutomaticUpdateCheck(enabled))
                commands.settings(HostSettingsCommand.Persist)
            }
        }
        checkButton.isEnabled = !update.busy
        checkButton.alpha = if (checkButton.isEnabled) 1f else 0.5f
        checkButton.text = context.getString(if (update.status == HostAppUpdateStatus.CHECKING) R.string.host_update_checking else if (update.status == HostAppUpdateStatus.NOT_CHECKED) R.string.host_update_check else R.string.host_update_check_again)
        checkStatus.text = statusText(update)
        checkStatus.setTextColor(if (update.status in setOf(HostAppUpdateStatus.FAILED, HostAppUpdateStatus.SOURCE_MISMATCH, HostAppUpdateStatus.UNSUPPORTED)) controls.palette.warning else controls.palette.secondaryText)
        failureDetail.text = update.failureDetail
        failureDetail.visibility = if (update.status == HostAppUpdateStatus.FAILED && !update.failureDetail.isNullOrBlank()) View.VISIBLE else View.GONE
        val release = update.release
        releasePanel.visibility = if (release != null && update.status != HostAppUpdateStatus.CHECKING) View.VISIBLE else View.GONE
        if (release != null) {
            releaseTitle.text = context.getString(R.string.host_update_available_version, release.versionName)
            releaseMeta.text = context.getString(R.string.host_update_release_meta, release.sizeBytes / (1024.0 * 1024.0), release.publishedAt.take(10))
            notes.text = release.releaseNotes
        }
        progress.visibility = if (update.status == HostAppUpdateStatus.DOWNLOADING) View.VISIBLE else View.GONE
        progress.progress = update.downloadPercent
        val ready = update.status in setOf(HostAppUpdateStatus.READY_TO_INSTALL, HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED)
        action.text = context.getString(when {
            update.status == HostAppUpdateStatus.DOWNLOADING -> R.string.host_update_downloading
            update.status == HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED -> R.string.host_update_allow_installation
            ready -> R.string.host_update_install
            else -> R.string.host_update_download
        })
        action.isEnabled = !update.busy && (!ready || update.canInstall)
        action.alpha = if (action.isEnabled) 1f else 0.5f
        installNote.text = context.getString(if (ready && !update.canInstall) R.string.host_update_disconnect_before_install else if (ready) R.string.host_update_install_note else R.string.host_update_download_note)
    }

    private fun statusText(update: HostAppUpdateUiState): String = when (update.status) {
        HostAppUpdateStatus.NOT_CHECKED -> context.getString(R.string.host_update_not_checked)
        HostAppUpdateStatus.CHECKING -> context.getString(R.string.host_update_checking)
        HostAppUpdateStatus.UP_TO_DATE -> context.getString(R.string.host_update_up_to_date)
        HostAppUpdateStatus.UNSUPPORTED -> context.getString(R.string.host_update_unsupported)
        HostAppUpdateStatus.SOURCE_MISMATCH -> context.getString(R.string.host_update_source_mismatch)
        HostAppUpdateStatus.DOWNLOADING -> context.getString(R.string.host_update_download_progress, update.downloadPercent)
        HostAppUpdateStatus.READY_TO_INSTALL -> context.getString(R.string.host_update_downloaded)
        HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED -> context.getString(R.string.host_update_permission_required)
        HostAppUpdateStatus.FAILED -> context.getString(when (update.failure) {
            HostAppUpdateFailure.NETWORK -> R.string.host_update_network_error
            HostAppUpdateFailure.INVALID_APK -> R.string.host_update_invalid_apk
            HostAppUpdateFailure.INSTALLATION -> R.string.host_update_install_error
            else -> R.string.host_update_invalid_response
        })
        HostAppUpdateStatus.AVAILABLE -> context.getString(R.string.host_update_checked_at,
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(update.checkedAtMillis)))
    }

    private fun fullWidth(top: Int = 0) = LayoutParams(-1, -2).apply { topMargin = context.dp(top) }
}
