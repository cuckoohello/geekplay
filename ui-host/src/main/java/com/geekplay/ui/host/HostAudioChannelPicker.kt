package com.geekplay.ui.host

import android.app.AlertDialog
import android.content.Context
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL
import com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL
import com.geekplay.vehicle.audio.AudioOutputRole
import java.io.Closeable

internal fun AudioOutputRole.label(context: Context): String = context.getString(when (this) {
    AudioOutputRole.MEDIA -> R.string.host_audio_role_media
    AudioOutputRole.NAVIGATION -> R.string.host_audio_role_navigation
    AudioOutputRole.ASSISTANT -> R.string.host_audio_role_assistant
    AudioOutputRole.PHONE -> R.string.host_audio_role_phone
})

private class HostAudioChannelGrid(
    private val controls: HostSettingsControls,
    context: Context,
    select: (Int) -> Unit,
) : LinearLayout(context) {
    private val buttons = linkedMapOf<Int, Button>()
    private var markers: Pair<Int?, Int?>? = null
    private var columns = 0

    init {
        orientation = VERTICAL
        for (number in MIN_AUDIO_OUTPUT_CHANNEL..MAX_AUDIO_OUTPUT_CHANNEL) {
            buttons[number] = controls.action(number.toString()) { select(number) }.apply {
                minWidth = 0
                minimumWidth = 0
                minimumHeight = context.dp(48)
                setPadding(context.dp(3), paddingTop, context.dp(3), paddingBottom)
            }
        }
        arrangeColumns(5)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val gap = context.dp(6)
            val minimumCell = maxOf(context.dp(48), buttons.values.maxOf { it.hostRequiredWidth() })
            val available = MeasureSpec.getSize(widthMeasureSpec) - paddingStart - paddingEnd
            arrangeColumns(((available + gap) / (minimumCell + gap)).coerceIn(1, 10))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun arrangeColumns(columns: Int) {
        if (this.columns == columns) return
        this.columns = columns
        buttons.values.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        removeAllViews()
        for (start in MIN_AUDIO_OUTPUT_CHANNEL..MAX_AUDIO_OUTPUT_CHANNEL step columns) {
            addView(LinearLayout(context).apply {
                isBaselineAligned = false
                for (number in start until start + columns) {
                    addView(buttons[number] ?: View(context), LayoutParams(0, -2, 1f).apply {
                        if (number != start) marginStart = context.dp(6)
                    })
                }
            }, LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        }
    }

    fun highlight(channel: Int?, savedChannel: Int?) {
        val next = channel to savedChannel
        if (markers == next) return
        markers = next
        buttons.forEach { (number, button) ->
            val saved = number == savedChannel
            button.isSelected = number == channel
            button.contentDescription = context.getString(
                if (saved) R.string.host_audio_channel_preview_saved else R.string.host_audio_channel_choose_sample, number)
            button.setTextColor(when {
                button.isSelected -> controls.palette.buttonText
                saved -> controls.palette.accent
                else -> controls.palette.primaryText
            })
            button.background = hostSettingsStateBackground(context,
                if (button.isSelected) controls.palette.accent else controls.palette.surfaceElevated,
                controls.palette.accentSurface, if (saved) controls.palette.accent else controls.palette.outline, 8)
        }
    }
}

/** Shared chooser. Its callers own playback, audio focus and when a selection is saved. */
class HostAudioChannelPicker internal constructor(
    private val context: Context,
    private val controls: HostSettingsControls,
    private val role: AudioOutputRole,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
    onStop: (() -> Unit)? = null,
    onConfirm: (() -> Unit)? = null,
    parentWindowToken: IBinder? = null,
) : Closeable {
    internal constructor(
        context: Context,
        controls: HostSettingsControls,
        role: AudioOutputRole,
        command: (HostSettingsCommand) -> Unit,
    ) : this(context, controls, role,
        onSelect = { command(HostSettingsCommand.SelectAudioChannel(role, it)) },
        onDismiss = { command(HostSettingsCommand.StopAudioChannelSample) },
        onStop = { command(HostSettingsCommand.StopAudioChannelSample) },
    )

    private val guided = onConfirm != null
    private val dialog: AlertDialog
    private val grid = HostAudioChannelGrid(controls, context, onSelect)
    private val current = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText)
    private val status = controls.text("", controls.metrics.noteSizeSp, controls.palette.secondaryText, bold = guided).apply {
        if (guided) accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val stop = onStop?.let { controls.action(context.getString(R.string.host_audio_sample_stop), onClick = it) }
    private val confirm = onConfirm?.let {
        controls.action(context.getString(R.string.host_audio_channel_use), primary = true, onClick = it).apply { isEnabled = false }
    }
    private val instruction = controls.text(context.getString(R.string.host_audio_sample_volume_hint),
        controls.metrics.noteSizeSp, if (guided) controls.palette.accentSurfaceText else controls.palette.primaryText, bold = guided)
    private val countdown = if (guided) controls.text("", controls.metrics.sectionTitleSizeSp, controls.palette.accent, bold = true).apply {
        isSingleLine = true
        gravity = Gravity.END
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    } else null

    private fun LinearLayout.addStatusLine() {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (guided) minimumHeight = context.dp(44)
            addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            stop?.let { addView(it) }
            countdown?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(12) }) }
        }, LinearLayout.LayoutParams(-1, -2).apply { if (!guided) topMargin = context.dp(16) })
    }

    init {
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(24), context.dp(12), context.dp(24), 0)
            val title = if (guided) R.string.host_audio_channel_preview_title else R.string.host_audio_channel_picker_title
            addView(controls.text(context.getString(title, role.label(context)), controls.metrics.sectionTitleSizeSp, controls.palette.primaryText, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(hostSettingsIconButton(context, android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.host_audio_channel_close), controls.palette, ::close),
                LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(24), 0, context.dp(24), context.dp(16))
            addView(current)
            if (guided) {
                instruction.setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                instruction.background = hostSettingsStateBackground(context, controls.palette.accentSurface,
                    controls.palette.accentSurface, controls.palette.accentSurface, 8)
                addView(instruction, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            }
            addView(grid)
            if (!guided) {
                addStatusLine()
                addView(instruction, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            }
        }
        val scroll = ScrollView(context).apply { addView(content) }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            if (confirm != null) addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(24), 0, context.dp(24), context.dp(16))
                addView(hostSettingsDivider(context, controls.palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))
                addStatusLine()
                addView(hostSettingsDivider(context, controls.palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)))
                addView(controls.actionRow(listOf(confirm)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val dark = android.graphics.Color.red(controls.palette.background) + android.graphics.Color.green(controls.palette.background) + android.graphics.Color.blue(controls.palette.background) < 384
        val theme = if (dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
        dialog = AlertDialog.Builder(android.view.ContextThemeWrapper(context, theme))
            .setView(body)
            .create()
        if (parentWindowToken != null) dialog.window?.let { window ->
            // Attach to the host window so its projection surface cannot cover the picker on API 22.
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
            window.attributes = window.attributes.apply { token = parentWindowToken }
        }
        dialog.setOnDismissListener { onDismiss() }
    }

    internal fun show(state: HostSettingsUiState) {
        if (!canEdit(state)) return
        refresh(state)
        show()
    }

    fun show() {
        dialog.show()
        val maximum = if (guided) 650 else (1080 * controls.metrics.scale).toInt()
        dialog.fitHostWindowWidth(context, maximum, 48)
    }

    internal fun refresh(state: HostSettingsUiState) {
        if (!canEdit(state)) {
            close()
            return
        }
        val channel = state.draft.audio.outputs[role]
        val sample = state.audioChannelSample
        val message = context.getString(when (sample.status) {
            HostAudioChannelSampleStatus.IDLE -> R.string.host_audio_sample_prompt
            HostAudioChannelSampleStatus.PLAYING -> R.string.host_audio_sample_playing
            HostAudioChannelSampleStatus.STOPPED -> R.string.host_audio_sample_stopped
            HostAudioChannelSampleStatus.FOCUS_REJECTED -> R.string.host_audio_sample_focus_rejected
            HostAudioChannelSampleStatus.FAILED -> R.string.host_audio_sample_failed
        }, sample.channel ?: 0, sample.error.orEmpty())
        render(channel, channel, message, sample.status == HostAudioChannelSampleStatus.PLAYING,
            warning = sample.status in setOf(HostAudioChannelSampleStatus.FOCUS_REJECTED, HostAudioChannelSampleStatus.FAILED))
    }

    fun renderPreview(currentChannel: Int?, previewChannel: Int?, hint: String, message: String,
        remaining: String?, canConfirm: Boolean, warning: Boolean) {
        instruction.text = hint
        countdown?.text = remaining.orEmpty()
        countdown?.visibility = if (remaining == null) View.GONE else View.VISIBLE
        confirm?.isEnabled = canConfirm
        confirm?.alpha = if (canConfirm) 1f else 0.55f
        render(currentChannel, previewChannel, message, playing = remaining != null, warning = warning)
    }

    private fun render(currentChannel: Int?, highlightedChannel: Int?, message: String, playing: Boolean, warning: Boolean) {
        current.text = currentChannel?.let {
            context.getString(if (guided) R.string.host_audio_channel_saved else R.string.host_audio_channel_current, it)
        }
            ?: context.getString(R.string.host_audio_channel_system_default)
        grid.highlight(highlightedChannel, currentChannel.takeIf { guided })
        stop?.visibility = if (playing) View.VISIBLE else View.GONE
        if (!android.text.TextUtils.equals(status.text, message)) status.text = message
        status.visibility = if (message.isNotEmpty()) View.VISIBLE else View.GONE
        status.setTextColor(when {
            playing -> controls.palette.success
            warning -> controls.palette.warning
            else -> controls.palette.secondaryText
        })
    }

    private fun canEdit(state: HostSettingsUiState) = state.protocolUiState.usesHostAudioOutput &&
        state.connection.phase !in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.CONNECTED, HostConnectionPhase.STOPPING)

    override fun close() = dialog.dismiss()
}
