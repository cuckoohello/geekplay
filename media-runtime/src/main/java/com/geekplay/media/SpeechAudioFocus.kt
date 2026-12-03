package com.geekplay.media

import android.media.AudioManager
import com.geekplay.vehicle.audio.AudioOutputSettings

/** Serialized by the media sink. Calls take priority over an overlapping assistant response. */
internal class SpeechAudioFocus(
    private var outputs: AudioOutputSettings,
    private val request: (Int) -> Boolean,
    private val abandon: () -> Unit,
) {
    private val active = mutableMapOf<Int, AudioStreamRole>()
    private var held: Int? = null

    fun start(id: Int, role: AudioStreamRole) {
        if (role == AudioStreamRole.PHONE || role == AudioStreamRole.ASSISTANT) {
            active[id] = role
            refresh()
        } else {
            stop(id)
        }
    }

    fun stop(id: Int) {
        if (active.remove(id) != null) refresh()
    }

    fun close() {
        active.clear()
        refresh()
    }

    fun update(settings: AudioOutputSettings) {
        outputs = settings
        refresh()
    }

    private fun refresh() {
        val stream = when {
            outputs.phone.requestFocus && AudioStreamRole.PHONE in active.values -> outputs.phone.channel ?: AudioManager.STREAM_VOICE_CALL
            outputs.assistant.requestFocus && AudioStreamRole.ASSISTANT in active.values -> outputs.assistant.channel ?: AudioManager.STREAM_MUSIC
            else -> null
        }
        if (stream == held) return
        if (held != null) abandon()
        held = stream?.takeIf(request)
    }
}
