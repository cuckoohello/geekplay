package com.geekplay.ui.host

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.geekplay.vehicle.audio.AudioOutputRole
import java.io.Closeable

internal fun AudioOutputRole.label(context: Context): String = context.getString(when (this) {
    AudioOutputRole.MEDIA -> R.string.host_audio_role_media
    AudioOutputRole.NAVIGATION -> R.string.host_audio_role_navigation
    AudioOutputRole.ASSISTANT -> R.string.host_audio_role_assistant
    AudioOutputRole.PHONE -> R.string.host_audio_role_phone
})

/** Displays one numeric chooser. The host owns audio, focus and the accepted settings draft. */
internal class HostAudioChannelPicker(
    private val context: Context,
    private val controls: HostSettingsControls,
    private val role: AudioOutputRole,
    private val command: (HostSettingsCommand) -> Unit,
) : Closeable {
    private val dialog: AlertDialog
    private val buttons = linkedMapOf<Int, Button>()
    private val current = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText)
    private val status = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText)
    private val stop = controls.action(context.getString(R.string.host_audio_sample_stop)) {
        command(HostSettingsCommand.StopAudioChannelSample)
    }

    init {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(24), context.dp(12), context.dp(24), context.dp(16))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(controls.text(context.getString(R.string.host_audio_channel_picker_title, role.label(context)), controls.metrics.sectionTitleSizeSp, controls.palette.primaryText, bold = true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(hostSettingsIconButton(context, android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.host_audio_channel_close), controls.palette, ::close),
                    LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
            })
            addView(current)
            val columns = if (context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density >= 900) 10 else 5
            for (start in com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL..com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL step columns) {
                addView(LinearLayout(context).apply {
                    isBaselineAligned = false
                    for (number in start until minOf(start + columns, com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL + 1)) {
                        val button = controls.action(number.toString()) {
                            command(HostSettingsCommand.SelectAudioChannel(role, number))
                        }.apply { contentDescription = context.getString(R.string.host_audio_channel_choose_sample, number) }
                        buttons[number] = button
                        addView(button, LinearLayout.LayoutParams(0, context.dp(controls.metrics.actionHeightDp), 1f).apply {
                            if (number != start) marginStart = context.dp(6)
                        })
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) })
            }
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(stop)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(16) })
            addView(controls.text(context.getString(R.string.host_audio_sample_volume_hint), controls.metrics.noteSizeSp, controls.palette.primaryText),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(12) })
        }
        val dark = android.graphics.Color.red(controls.palette.background) + android.graphics.Color.green(controls.palette.background) + android.graphics.Color.blue(controls.palette.background) < 384
        val theme = if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
        dialog = AlertDialog.Builder(android.view.ContextThemeWrapper(context, theme))
            .setView(content)
            .create()
        dialog.setOnDismissListener { command(HostSettingsCommand.StopAudioChannelSample) }
    }

    fun show(state: HostSettingsUiState) {
        refresh(state)
        dialog.show()
        dialog.window?.setLayout(
            minOf(context.dp((1080 * controls.metrics.scale).toInt()), context.resources.displayMetrics.widthPixels - context.dp(48)),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    fun refresh(state: HostSettingsUiState) {
        if (state.connection.phase in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.CONNECTED, HostConnectionPhase.STOPPING) || !state.protocolUiState.usesHostAudioOutput) {
            close()
            return
        }
        val channel = state.draft.audio.outputs[role]
        current.text = channel?.let { context.getString(R.string.host_audio_channel_current, it) }
            ?: context.getString(R.string.host_audio_channel_system_default)
        buttons.forEach { (number, button) ->
            button.isSelected = number == channel
            button.setTextColor(if (button.isSelected) controls.palette.buttonText else controls.palette.primaryText)
            button.background = hostSettingsStateBackground(context,
                if (button.isSelected) controls.palette.accent else controls.palette.surfaceElevated,
                controls.palette.accentSurface, controls.palette.outline, 8)
        }
        val sample = state.audioChannelSample
        stop.visibility = if (sample.status == HostAudioChannelSampleStatus.PLAYING) View.VISIBLE else View.GONE
        status.text = context.getString(when (sample.status) {
            HostAudioChannelSampleStatus.IDLE -> R.string.host_audio_sample_prompt
            HostAudioChannelSampleStatus.PLAYING -> R.string.host_audio_sample_playing
            HostAudioChannelSampleStatus.STOPPED -> R.string.host_audio_sample_stopped
            HostAudioChannelSampleStatus.FOCUS_REJECTED -> R.string.host_audio_sample_focus_rejected
            HostAudioChannelSampleStatus.FAILED -> R.string.host_audio_sample_failed
        }, sample.channel ?: 0, sample.error.orEmpty())
        status.setTextColor(when (sample.status) {
            HostAudioChannelSampleStatus.PLAYING -> controls.palette.success
            HostAudioChannelSampleStatus.FOCUS_REJECTED, HostAudioChannelSampleStatus.FAILED -> controls.palette.warning
            else -> controls.palette.secondaryText
        })
    }

    override fun close() = dialog.dismiss()
}
