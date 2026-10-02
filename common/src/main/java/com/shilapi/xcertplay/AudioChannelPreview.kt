package com.shilapi.xcertplay

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.shilapi.xcertplay.media.AudioOutputRoute
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sin

/** One cancellable output-stream preview. Navigation uses its dedicated routing/focus test. */
internal class AudioChannelPreview(
    context: Context,
    private val onUnavailable: (Int) -> Unit,
) : Closeable {
    private val manager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private val activeTrack = AtomicReference<AudioTrack?>()
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "geekplay-media-preview").apply { isDaemon = true }
    }
    @Volatile private var closed = false

    @Suppress("DEPRECATION")
    fun play(streamType: Int, focusEnabled: Boolean) {
        require(streamType in AudioOutputRoute.selectableStreamTypes)
        if (closed) return
        worker.execute {
            var track: AudioTrack? = null
            var requestedFocus = false
            val listener = AudioManager.OnAudioFocusChangeListener {}
            try {
                if (closed) return@execute
                val minimum = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                )
                check(minimum > 0)
                val bufferBytes = maxOf(minimum, SAMPLE_RATE / 10 * 2)
                val built = AudioTrack(
                    streamType,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                    AudioTrack.MODE_STREAM,
                )
                track = built
                check(built.state == AudioTrack.STATE_INITIALIZED)
                activeTrack.set(built)
                if (closed) return@execute
                if (focusEnabled && manager != null) {
                    requestedFocus = true
                    check(manager.requestAudioFocus(listener,
                        streamType,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
                }
                built.setVolume(0.5f)
                built.play()
                val pcm = tone()
                var offset = 0
                while (offset < pcm.size && !closed) {
                    // Three-argument blocking write is supported on API 21.
                    val count = built.write(pcm, offset, minOf(2048, pcm.size - offset))
                    check(count > 0)
                    offset += count
                }
                // Let the final queued samples drain before releasing the track.
                val deadline = System.nanoTime() + 1_000_000_000L
                while (!closed && built.playbackHeadPosition < pcm.size / 2 &&
                    System.nanoTime() < deadline) Thread.sleep(20)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (error: Exception) {
                android.util.Log.w(
                    "GeekPlayAudioPreview",
                    "Preview unavailable stream=$streamType",
                    error,
                )
                handler.post { if (!closed) onUnavailable(streamType) }
            } finally {
                activeTrack.compareAndSet(track, null)
                track?.let {
                    runCatching { it.stop() }
                    runCatching { it.release() }
                }
                if (requestedFocus) runCatching { manager?.abandonAudioFocus(listener) }
            }
        }
    }

    override fun close() {
        closed = true
        activeTrack.get()?.let { runCatching { it.stop() } }
        worker.shutdownNow()
    }

    private fun tone(): ByteArray {
        val samples = SAMPLE_RATE * 600 / 1000
        val fadeSamples = SAMPLE_RATE / 100
        return ByteArray(samples * 2).also { pcm ->
            for (index in 0 until samples) {
                val fade = minOf(1.0, index.toDouble() / fadeSamples,
                    (samples - index - 1).toDouble() / fadeSamples).coerceAtLeast(0.0)
                val value = (sin(2.0 * Math.PI * 880 * index / SAMPLE_RATE) *
                    fade * Short.MAX_VALUE * 0.45).toInt()
                pcm[index * 2] = value.toByte()
                pcm[index * 2 + 1] = (value ushr 8).toByte()
            }
        }
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
