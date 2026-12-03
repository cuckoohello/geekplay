package com.geekplay.platform.android.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.io.Closeable
import kotlin.math.PI
import kotlin.math.sin

sealed interface AudioChannelSampleResult {
    data object Playing : AudioChannelSampleResult
    data object FocusRejected : AudioChannelSampleResult
    data class Failed(val message: String) : AudioChannelSampleResult
}

/** One short, explicitly requested sample. No volume changes, retries or alternate routes. */
class AudioChannelSamplePlayer(
    context: Context,
    private val onStopped: () -> Unit,
) : Closeable {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var focusHeld = false
    private val finish = Runnable { close(); onStopped() }
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change < 0) { close(); onStopped() }
    }

    @Suppress("DEPRECATION")
    fun play(channel: Int): AudioChannelSampleResult {
        require(channel in com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL..com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL)
        close()
        try {
            focusHeld = audio.requestAudioFocus(focusListener, channel, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!focusHeld) return AudioChannelSampleResult.FocusRejected
            val pcm = sample
            val output = AudioTrack(channel, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, pcm.size, AudioTrack.MODE_STATIC)
            track = output
            check(output.write(pcm, 0, pcm.size) == pcm.size) { "Could not load the audio sample" }
            check(output.state == AudioTrack.STATE_INITIALIZED) { "Audio channel did not initialize" }
            output.play()
            handler.postDelayed(finish, DURATION_MS)
            return AudioChannelSampleResult.Playing
        } catch (failure: Exception) {
            close()
            return AudioChannelSampleResult.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    @Suppress("DEPRECATION")
    override fun close() {
        handler.removeCallbacks(finish)
        track?.let { output ->
            track = null
            try {
                if (output.state == AudioTrack.STATE_INITIALIZED) {
                    runCatching { output.stop() }.onFailure { android.util.Log.w("AudioChannelSample", "Could not stop sample", it) }
                }
            } finally { output.release() }
        }
        if (focusHeld) {
            focusHeld = false
            audio.abandonAudioFocus(focusListener)
        }
    }

    companion object {
        const val DURATION_MS = 3_000L
        private const val SAMPLE_RATE = 22_050
        private val frequencies = doubleArrayOf(440.0, 550.0, 660.0)
        private val sample by lazy {
            ByteArray(SAMPLE_RATE * 3 * 2).also { pcm -> for (index in 0 until SAMPLE_RATE * 3) {
                val t = index.toDouble() / SAMPLE_RATE
                val beat = t % 0.5
                val envelope = minOf(1.0, beat / 0.02, (0.45 - beat) / 0.04).coerceAtLeast(0.0)
                val frequency = frequencies[(t / 0.5).toInt() % 3]
                val value = (sin(2 * PI * frequency * t) * envelope * 6_000).toInt()
                pcm[index * 2] = value.toByte()
                pcm[index * 2 + 1] = (value shr 8).toByte()
            } }
        }
    }
}
