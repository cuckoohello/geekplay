package com.geekplay

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.SteeringWheelSettings
import com.geekplay.platform.android.audio.AudioChannelSampleEnd
import com.geekplay.platform.android.audio.AudioChannelSamplePlayer
import com.geekplay.platform.android.audio.AudioChannelSampleResult
import com.geekplay.media.MICROPHONE_CAPTURE_RATE_HZ
import com.geekplay.ui.host.HeadUnitSetupAction
import com.geekplay.ui.host.HostAudioChannelPicker
import com.geekplay.ui.host.HostHeadUnitSetupView
import com.geekplay.ui.host.HostMicrophoneMeter
import com.geekplay.ui.host.HostMicrophoneTestUiState
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.R as HostR
import com.geekplay.vehicle.audio.AudioOutputRole
import com.geekplay.vehicle.input.VehicleInputCommand
import java.io.Closeable

internal class HeadUnitSetupController(
    private val activity: ComponentActivity,
    private val settings: HostSettingsController,
    private val canTest: () -> Boolean,
    private val oemVoiceKey: Boolean,
    private val requestMicrophone: ((Boolean) -> Unit) -> Unit,
    private val saved: () -> Unit,
) : Closeable {
    private enum class Page { MENU, VIDEO, SOUND, MICROPHONE, STEERING }
    private var view: HostHeadUnitSetupView? = null
    private var obscured = emptyMap<View, Int>()
    private var page = Page.MENU
    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when (page) {
                Page.MENU -> dismiss()
                Page.MICROPHONE -> go(Page.SOUND)
                else -> go(Page.MENU)
            }
        }
    }
    private data class SoundPicker(val role: AudioOutputRole, val dialog: HostAudioChannelPicker)
    private sealed interface SoundPreview {
        val channel: Int
        data class Playing(override val channel: Int, val endsAt: Long) : SoundPreview
        data class Finished(override val channel: Int) : SoundPreview
        data class Unavailable(override val channel: Int, val message: Int) : SoundPreview
    }
    private var soundPicker: SoundPicker? = null
    private var soundPreview: SoundPreview? = null
    private val handler = Handler(Looper.getMainLooper())
    private val soundTick = Runnable(::renderSoundPicker)
    private val sample = lazy { AudioChannelSamplePlayer(activity) { result ->
        val playing = soundPreview as? SoundPreview.Playing
        if (playing != null) {
            soundPreview = when (result) {
                AudioChannelSampleEnd.COMPLETED -> SoundPreview.Finished(playing.channel)
                AudioChannelSampleEnd.INTERRUPTED -> SoundPreview.Unavailable(playing.channel, R.string.setup_sound_interrupted)
            }
            renderSoundPicker()
        }
    } }
    private var microphoneGranted: Boolean? = null
    private var micReading: HostMicrophoneMeter? = null
    private var micPeak = 0
    private var micClip: ByteArray? = null
    private var micPlayback = false
    private var micError: Int? = null
    private val mic = lazy { SetupMicrophoneCapture(activity, { peak ->
        micPeak = peak
        updateMicrophoneReading()
    }, { captured ->
        if (view != null && page == Page.MICROPHONE && canTest()) {
            micClip = captured
            if (captured == null) micError = R.string.setup_mic_failed
            render()
        }
    }) }
    private val micPlayer = lazy { AudioChannelSamplePlayer(activity) {
        micPlayback = false
        if (page == Page.MICROPHONE) render()
    } }
    private data class KeyLearning(val command: VehicleInputCommand, val key: Int? = null)
    private var keyLearning: KeyLearning? = null
    private val product get() = settings.currentProduct

    fun open(root: FrameLayout, palette: HostSettingsPalette) {
        if (view != null || !canTest()) return
        obscured = (0 until root.childCount).map(root::getChildAt).associateWith { it.importantForAccessibility }
        obscured.keys.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        val ui = HostHeadUnitSetupView(activity, palette)
        view = ui
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.setAccessibilityPaneTitle(ui, text(R.string.setup_title))
        activity.onBackPressedDispatcher.addCallback(back)
        render()
    }

    fun captureKey(key: Int): Boolean {
        val learning = keyLearning ?: return false
        if (view == null || !canTest() || page != Page.STEERING || learning.key != null ||
            key !in SteeringWheelSettings.MIN_KEY_CODE..SteeringWheelSettings.MAX_KEY_CODE ||
            key in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER,
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
        ) return false
        keyLearning = if (product.steeringWheel.keyMappings[key] == learning.command) {
            Toast.makeText(activity, R.string.setup_key_already_bound, Toast.LENGTH_SHORT).show()
            null
        } else learning.copy(key = key)
        render()
        return true
    }

    fun pause() {
        if (view == null) return
        if (page == Page.MICROPHONE || page == Page.SOUND || keyLearning != null) {
            stopTools()
            render()
        }
    }

    fun configurationChanged() {
        if (view == null) return
        if (soundPicker == null) {
            stopTools()
        } else {
            val playing = soundPreview as? SoundPreview.Playing
            if (playing != null) {
                stopSound()
                soundPreview = SoundPreview.Unavailable(playing.channel, R.string.setup_sound_interrupted)
                renderSoundPicker()
            }
        }
        view?.post { render() }
    }

    fun dismiss() {
        if (view == null) return
        stopTools()
        view?.let { (it.parent as? FrameLayout)?.removeView(it) }
        view = null
        obscured.forEach { (child, previous) -> child.importantForAccessibility = previous }
        obscured = emptyMap()
        back.remove()
        page = Page.MENU
        microphoneGranted = null
    }

    override fun close() = dismiss()

    private fun stopTools() {
        keyLearning = null
        micReading = null
        if (mic.isInitialized()) mic.value.close()
        if (micPlayer.isInitialized()) micPlayer.value.close()
        micPlayback = false
        micClip = null
        micError = null
        micPeak = 0
        closeSoundPicker()
    }

    private fun stopSound() {
        handler.removeCallbacks(soundTick)
        soundPreview = null
        if (sample.isInitialized()) sample.value.close()
    }

    private fun closeSoundPicker() {
        val picker = soundPicker
        soundPicker = null
        stopSound()
        picker?.dialog?.close()
    }

    private fun go(next: Page) {
        if (!canTest()) { dismiss(); return }
        stopTools()
        page = next
        render()
    }

    private fun render() {
        val ui = view ?: return
        val title = text(when (page) {
            Page.MENU -> R.string.setup_title
            Page.VIDEO -> R.string.setup_video
            Page.SOUND -> R.string.setup_sound
            Page.MICROPHONE -> R.string.setup_mic
            Page.STEERING -> R.string.setup_steering
        })
        fun show(subtitle: String, footer: Int, vararg actions: HeadUnitSetupAction, content: HostHeadUnitSetupView.Content.() -> Unit) {
            ui.show(title, subtitle, if (page == Page.MENU) activity.getString(com.geekplay.ui.host.R.string.host_check_title)
                else text(if (page == Page.MICROPHONE) R.string.setup_sound else R.string.setup_title), back::handleOnBackPressed,
                text(footer), actions.toList(), content)
        }
        when (page) {
            Page.MENU -> show(text(R.string.setup_subtitle), R.string.setup_footer) {
                entry(text(R.string.setup_video), text(R.string.setup_video_desc)) { go(Page.VIDEO) }
                entry(text(R.string.setup_sound), text(R.string.setup_sound_desc)) { go(Page.SOUND) }
                entry(text(R.string.setup_steering), text(R.string.setup_steering_desc)) { go(Page.STEERING) }
            }
            Page.VIDEO -> show(text(R.string.setup_video_desc), R.string.setup_video_footer) {
                caption(text(R.string.setup_video_connection_required))
            }
            Page.SOUND -> show(text(R.string.setup_sound_subtitle), R.string.setup_sound_footer,
                action(R.string.setup_mic_open) { go(Page.MICROPHONE) }) {
                title(text(HostR.string.host_audio_channels))
                listOf(AudioOutputRole.MEDIA, AudioOutputRole.NAVIGATION, AudioOutputRole.PHONE, AudioOutputRole.ASSISTANT).forEach { item ->
                    val current = product.audio.outputs[item]
                    binding(roleName(item), routeName(current), action(HostR.string.host_audio_channel_choose) { openSoundPicker(item) },
                        actionDescription = text(HostR.string.host_audio_channel_role_choose, roleName(item)))
                }
            }
            Page.MICROPHONE -> {
                val running = mic.isInitialized() && mic.value.recording
                show(text(R.string.setup_mic_subtitle), R.string.setup_mic_footer,
                    action(if (running) R.string.setup_stop_test else R.string.setup_start_test, primary = micClip == null,
                        enabled = !micPlayback) { toggleMicrophone() },
                    action(if (micPlayback) R.string.setup_mic_stop_replay else R.string.setup_mic_replay,
                        primary = micClip != null, enabled = !running && micClip != null) { playMicrophonePreview() }) {
                    title(text(R.string.setup_mic_input))
                    micReading = microphoneMeter()
                    updateMicrophoneReading()
                }
            }
            Page.STEERING -> show(text(R.string.setup_steering_subtitle), R.string.setup_steering_footer) {
                columns({
                    title(text(R.string.setup_keys_regular))
                    VehicleInputCommand.entries.filterNot { oemVoiceKey && it == VehicleInputCommand.VOICE_ASSISTANT }.forEach { command ->
                        steeringBinding(command)
                    }
                }, {
                    if (oemVoiceKey) {
                        title(text(R.string.setup_keys_oem))
                        reading(keyName(VehicleInputCommand.VOICE_ASSISTANT), text(R.string.setup_keys_adapter))
                    }
                    caption(text(R.string.setup_keys_session))
                })
            }
        }
    }

    private fun HostHeadUnitSetupView.Content.steeringBinding(command: VehicleInputCommand) {
        val mappings = product.steeringWheel.keyMappings
        val learning = keyLearning?.takeIf { it.command == command }
        val key = learning?.key
        val cancel = action(R.string.setup_key_cancel) { keyLearning = null; render() }
        when {
            key != null -> {
                val conflict = mappings[key]?.takeUnless { it == command }
                val value = if (conflict == null) text(R.string.setup_key_detected, key)
                    else text(R.string.setup_key_replaces, key, keyName(conflict))
                binding(keyName(command), value,
                    action(if (conflict == null) R.string.setup_key_bind else R.string.setup_key_replace, primary = true) {
                        if (keyLearning == learning && saveProduct { settings ->
                            val keys = settings.steeringWheel
                            if (keys.keyMappings[key] == command) settings else settings.copy(steeringWheel = keys.learn(key, command))
                        }) {
                            keyLearning = null
                            render()
                        }
                    }, secondaryAction = cancel)
            }
            learning != null -> binding(keyName(command), text(R.string.setup_keys_press), cancel)
            else -> {
                val assigned = mappings.filterValues { it == command }.keys.sorted()
                    .joinToString { text(R.string.setup_key_code, it) }.ifBlank { text(R.string.setup_key_unassigned) }
                binding(keyName(command), assigned, action(R.string.setup_key_learn) {
                    if (canTest()) { keyLearning = KeyLearning(command); render() }
                })
            }
        }
    }

    private fun playSound(selected: Int) {
        if (!canTest() || soundPicker == null) return
        soundPreview = when (sample.value.play(selected)) {
            AudioChannelSampleResult.Playing -> SoundPreview.Playing(selected, SystemClock.uptimeMillis() + AudioChannelSamplePlayer.DURATION_MS)
            AudioChannelSampleResult.FocusRejected -> SoundPreview.Unavailable(selected, R.string.setup_sound_focus)
            is AudioChannelSampleResult.Failed -> SoundPreview.Unavailable(selected, R.string.setup_sound_failed)
        }
        renderSoundPicker()
    }

    private fun openSoundPicker(role: AudioOutputRole) {
        val ui = view ?: return
        if (!canTest()) return
        closeSoundPicker()
        lateinit var dialog: HostAudioChannelPicker
        dialog = ui.audioChannelPicker(role,
            onSelect = ::playSound,
            onDismiss = { if (soundPicker?.dialog === dialog) { soundPicker = null; stopSound() } },
            onConfirm = confirm@{
                if (soundPicker?.dialog !== dialog) return@confirm
                val finished = soundPreview as? SoundPreview.Finished ?: return@confirm
                if (!saveProduct { it.copy(audio = it.audio.copy(outputs = it.audio.outputs.with(role, finished.channel))) }) return@confirm
                closeSoundPicker()
                render()
            },
        )
        soundPicker = SoundPicker(role, dialog)
        renderSoundPicker()
        dialog.show()
    }

    private fun renderSoundPicker() {
        val picker = soundPicker ?: return
        val preview = soundPreview
        val playing = preview is SoundPreview.Playing
        val phone = picker.role == AudioOutputRole.PHONE
        val hint = text(when {
            phone && playing -> R.string.setup_sound_phone_adjust_now
            phone -> R.string.setup_sound_phone_adjust
            playing -> R.string.setup_sound_adjust_now
            else -> R.string.setup_sound_adjust
        })
        val message = when (preview) {
            null -> text(R.string.setup_sound_prompt, AudioChannelSamplePlayer.DURATION_MS / 1_000L)
            is SoundPreview.Playing -> text(R.string.setup_sound_playing, preview.channel)
            is SoundPreview.Finished -> text(R.string.setup_sound_finished, preview.channel)
            is SoundPreview.Unavailable -> text(preview.message)
        }
        handler.removeCallbacks(soundTick)
        val remaining = (preview as? SoundPreview.Playing)?.let {
            val ms = it.endsAt - SystemClock.uptimeMillis()
            val seconds = ((ms + 999L) / 1_000L).coerceAtLeast(1L)
            if (seconds > 1L) handler.postAtTime(soundTick, it.endsAt - (seconds - 1L) * 1_000L)
            text(R.string.setup_sound_seconds, seconds)
        }
        picker.dialog.renderPreview(product.audio.outputs[picker.role], preview?.channel, hint, message, remaining,
            canConfirm = preview is SoundPreview.Finished && canTest(), warning = preview is SoundPreview.Unavailable)
    }

    private fun toggleMicrophone() {
        if (!canTest()) return
        if (mic.isInitialized() && mic.value.recording) { mic.value.finish(); return }
        val origin = view
        requestMicrophone { granted ->
            if (view !== origin || page != Page.MICROPHONE || !canTest()) return@requestMicrophone
            microphoneGranted = granted
            if (granted) {
                micClip = null; micError = null; micPeak = 0
                mic.value.start()
            }
            render()
        }
    }

    private fun updateMicrophoneReading() {
        val recording = mic.isInitialized() && mic.value.recording
        val label = when {
            microphoneGranted == false -> text(R.string.setup_mic_denied)
            micError != null -> text(requireNotNull(micError))
            recording -> text(R.string.setup_mic_recording)
            micPlayback -> text(R.string.setup_mic_replaying)
            micClip != null -> text(R.string.setup_mic_ready)
            else -> text(R.string.setup_mic_idle)
        }
        micReading?.render(HostMicrophoneTestUiState(running = recording, peakPercent = micPeak, status = label))
    }

    private fun playMicrophonePreview() {
        if (!canTest()) return
        if (micPlayback) { micPlayer.value.close(); micPlayback = false; render(); return }
        val clip = micClip ?: return
        micError = null
        val channel = product.audio.outputs.media ?: AudioManager.STREAM_MUSIC
        when (micPlayer.value.playMonoPcm(channel, clip, MICROPHONE_CAPTURE_RATE_HZ)) {
            AudioChannelSampleResult.Playing -> micPlayback = true
            AudioChannelSampleResult.FocusRejected -> micError = R.string.setup_mic_replay_focus
            is AudioChannelSampleResult.Failed -> micError = R.string.setup_mic_replay_failed
        }
        render()
    }

    private fun saveProduct(update: (ProductSettings) -> ProductSettings): Boolean {
        if (!canTest()) return false
        try {
            settings.applySetup(update) { it }
        } catch (error: Exception) {
            android.util.Log.w("GeekPlaySetup", "Could not save the setting", error)
            Toast.makeText(activity, R.string.setup_save_failed, Toast.LENGTH_SHORT).show()
            return false
        }
        saved()
        Toast.makeText(activity, R.string.setup_saved, Toast.LENGTH_SHORT).show()
        return true
    }

    private fun action(label: Int, primary: Boolean = false, enabled: Boolean = true, run: () -> Unit) =
        HeadUnitSetupAction(text(label), primary, enabled, run)
    private fun routeName(channel: Int?) = channel?.let { text(R.string.setup_channel_value, it) } ?: text(R.string.setup_default_route)
    private fun text(id: Int, vararg args: Any) = activity.getString(id, *args)
    private fun roleName(role: AudioOutputRole) = text(when (role) {
        AudioOutputRole.MEDIA -> R.string.setup_media
        AudioOutputRole.NAVIGATION -> R.string.setup_navigation
        AudioOutputRole.PHONE -> R.string.setup_phone
        AudioOutputRole.ASSISTANT -> R.string.setup_assistant
    })
    private fun keyName(key: VehicleInputCommand) = text(when (key) {
        VehicleInputCommand.MEDIA_PREVIOUS -> R.string.setup_previous
        VehicleInputCommand.MEDIA_NEXT -> R.string.setup_next
        VehicleInputCommand.MEDIA_PLAY_PAUSE -> R.string.setup_play_pause
        VehicleInputCommand.VOICE_ASSISTANT -> R.string.setup_assistant
    })
}
