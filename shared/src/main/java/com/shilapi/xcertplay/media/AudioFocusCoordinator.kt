package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioManager

/** One focus owner for all non-navigation tracks; E01 navigation keeps its own policy. */
internal class AudioFocusCoordinator(
    private val enabled: Boolean,
    private val request: (AudioManager.OnAudioFocusChangeListener, Int, Int) -> Boolean,
    private val abandon: (AudioManager.OnAudioFocusChangeListener) -> Unit,
) {
    @Suppress("DEPRECATION")
    constructor(context: Context?, enabled: Boolean) : this(
        enabled,
        request = { listener, stream, gain ->
            val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            manager?.requestAudioFocus(listener, stream, gain) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        },
        abandon = { listener ->
            val manager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            manager?.abandonAudioFocus(listener)
            Unit
        },
    )

    private data class Entry(
        val channel: AudioChannel,
        val stream: Int,
        val volume: (Float) -> Unit,
    )

    private val active = LinkedHashMap<Any, Entry>()
    private var requested: Pair<AudioChannel, Int>? = null
    private var volume = 1f
    private var closed = false
    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(this) {
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> volume = 0.2f
                AudioManager.AUDIOFOCUS_GAIN -> volume = 1f
                // Keep playing on ROMs which do not deliver a later gain after loss.
                else -> return@synchronized
            }
            active.values.forEach { entry -> runCatching { entry.volume(volume) } }
        }
    }

    @Synchronized
    fun acquire(owner: Any, channel: AudioChannel, stream: Int, setVolume: (Float) -> Unit) {
        if (!enabled || closed || channel == AudioChannel.NAVIGATION) return
        active[owner] = Entry(channel, stream, setVolume)
        runCatching { setVolume(volume) }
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
        if (requested != null) runCatching { abandon(listener) }
        requested = null
        if (primary == null) {
            volume = 1f
            return
        }
        val gain = when (primary.channel) {
            AudioChannel.MEDIA -> AudioManager.AUDIOFOCUS_GAIN
            AudioChannel.PHONE -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            AudioChannel.ASSISTANT -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            AudioChannel.NAVIGATION -> return
        }
        if (runCatching { request(listener, primary.stream, gain) }.getOrDefault(false)) {
            requested = next
        }
    }
}
