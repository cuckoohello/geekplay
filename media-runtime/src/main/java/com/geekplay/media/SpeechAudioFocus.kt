package com.geekplay.media

import com.geekplay.platform.android.audio.SpeechAudioRoutes

/** Serialized by the media sink. Calls take priority over an overlapping assistant response. */
internal class SpeechAudioFocus(
    private val routes: SpeechAudioRoutes,
    private val request: (Int) -> Boolean,
    private val abandon: () -> Unit,
) {
    private val active = mutableMapOf<Int, AudioStreamRole>()
    private var held: Int? = null

    fun start(id: Int, role: AudioStreamRole) {
        if (role == AudioStreamRole.PHONE && routes.phone != null ||
            role == AudioStreamRole.ASSISTANT && routes.assistant != null
        ) {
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

    private fun refresh() {
        val stream = when {
            AudioStreamRole.PHONE in active.values -> routes.phone
            AudioStreamRole.ASSISTANT in active.values -> routes.assistant
            else -> null
        }
        if (stream == held) return
        if (held != null) abandon()
        held = stream?.takeIf(request)
    }
}
