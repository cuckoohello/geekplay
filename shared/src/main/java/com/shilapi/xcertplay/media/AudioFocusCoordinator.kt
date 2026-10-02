package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioManager
import android.util.Log

/** One transient focus owner shared by phone and assistant tracks. */
internal class AudioFocusCoordinator(
    private val request: (AudioManager.OnAudioFocusChangeListener, Int, Int) -> Boolean,
    private val abandon: (AudioManager.OnAudioFocusChangeListener) -> Unit,
    private val report: (String) -> Unit = {},
) {
    @Suppress("DEPRECATION")
    constructor(
        context: Context?,
        report: (String) -> Unit = {},
    ) : this(
        request = { listener, stream, gain ->
            val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            manager?.requestAudioFocus(listener, stream, gain) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        },
        abandon = { listener ->
            val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            manager?.abandonAudioFocus(listener)
            Unit
        },
        report = report,
    )

    private data class Entry(
        val channel: AudioChannel,
        val stream: Int,
    )

    private val active = LinkedHashMap<Any, Entry>()
    private var requested: Pair<AudioChannel, Int>? = null
    private var closed = false
    private val listener = AudioManager.OnAudioFocusChangeListener {}

    @Synchronized
    fun acquire(owner: Any, channel: AudioChannel, stream: Int) {
        if (closed || (channel != AudioChannel.PHONE && channel != AudioChannel.ASSISTANT)) return
        active[owner] = Entry(channel, stream)
        refresh()
    }

    @Synchronized
    fun release(owner: Any) {
        if (active.remove(owner) != null) refresh()
    }

    @Synchronized
    fun close() {
        closed = true
        active.clear()
        refresh()
    }

    private fun refresh() {
        val primary = active.values.maxByOrNull {
            when (it.channel) {
                AudioChannel.PHONE -> 3
                AudioChannel.ASSISTANT -> 2
                AudioChannel.MEDIA -> 1
                AudioChannel.NAVIGATION -> 0
            }
        }
        val next = primary?.let { it.channel to it.stream }
        if (next == requested) return
        requested?.let { previous ->
            runCatching { abandon(listener) }
            emit("Audio: focus abandoned channel=${previous.first} stream=${previous.second}")
        }
        requested = null
        if (primary == null) return
        val gain = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val granted = runCatching { request(listener, primary.stream, gain) }.getOrDefault(false)
        emit(
            "Audio: focus requested channel=${primary.channel} stream=${primary.stream} " +
                "gain=$gain granted=$granted",
        )
        if (granted) {
            requested = next
        }
    }

    private fun emit(message: String) {
        runCatching { Log.i(TAG, message) }
        runCatching { report(message) }
    }

    private companion object {
        const val TAG = "GeekPlayAudioFocus"
    }
}
