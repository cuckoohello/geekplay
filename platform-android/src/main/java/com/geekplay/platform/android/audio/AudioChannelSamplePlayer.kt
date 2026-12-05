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

enum class AudioChannelSampleEnd { COMPLETED, INTERRUPTED }

/** One short, explicitly requested sample. No volume changes, retries or alternate routes. */
class AudioChannelSamplePlayer(
    context: Context,
    private val onEnded: (AudioChannelSampleEnd) -> Unit,
) : Closeable {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private val finish = Runnable { end(AudioChannelSampleEnd.COMPLETED) }

    fun play(channel: Int): AudioChannelSampleResult = playMonoPcm(channel, sample, SAMPLE_RATE)

    @Suppress("DEPRECATION")
    fun playMonoPcm(channel: Int, pcm: ByteArray, sampleRate: Int): AudioChannelSampleResult {
        require(channel in com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL..com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL)
        require(pcm.isNotEmpty() && pcm.size % 2 == 0 && sampleRate > 0)
        close()
        try {
            val listener = object : AudioManager.OnAudioFocusChangeListener {
                override fun onAudioFocusChange(change: Int) {
                    if (change < 0 && focusListener === this) end(AudioChannelSampleEnd.INTERRUPTED)
                }
            }
            if (audio.requestAudioFocus(listener, channel, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                return AudioChannelSampleResult.FocusRejected
            }
            focusListener = listener
            val output = AudioTrack(channel, sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, pcm.size, AudioTrack.MODE_STATIC)
            track = output
            check(output.write(pcm, 0, pcm.size) == pcm.size) { "Could not load the audio sample" }
            check(output.state == AudioTrack.STATE_INITIALIZED) { "Audio channel did not initialize" }
            output.play()
            handler.postDelayed(finish, pcm.size * 1_000L / (2L * sampleRate))
            return AudioChannelSampleResult.Playing
        } catch (failure: Exception) {
            close()
            return AudioChannelSampleResult.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    private fun end(result: AudioChannelSampleEnd) {
        close()
        onEnded(result)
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
        focusListener?.let { listener ->
            focusListener = null
            audio.abandonAudioFocus(listener)
        }
    }

    companion object {
        const val DURATION_MS = 3_000L
        private const val SAMPLE_RATE = 22_050
        private val frequencies = doubleArrayOf(440.0, 550.0, 660.0)
        private val sample by lazy {
            val frames = (SAMPLE_RATE * DURATION_MS / 1_000L).toInt()
            ByteArray(frames * 2).also { pcm -> for (index in 0 until frames) {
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
