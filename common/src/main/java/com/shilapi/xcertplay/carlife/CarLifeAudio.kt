package com.shilapi.xcertplay.carlife

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.shilapi.xcertplay.navigationMixingStyle
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class CarLifeAudioConfig(
    val sampleRate: Int,
    val channelConfig: Int,
    val sampleFormat: Int,
) {
    val channelCount: Int
        get() = when (channelConfig) {
            1, AudioFormat.CHANNEL_OUT_MONO -> 1
            2, AudioFormat.CHANNEL_OUT_STEREO -> 2
            else -> throw CarLifeProtocolException(
                "Unsupported CarLife audio channel config $channelConfig",
            )
        }

    val androidEncoding: Int
        get() = when (sampleFormat) {
            8, AudioFormat.ENCODING_PCM_8BIT -> AudioFormat.ENCODING_PCM_8BIT
            16, AudioFormat.ENCODING_PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
            else -> throw CarLifeProtocolException(
                "Unsupported CarLife PCM sample format $sampleFormat",
            )
        }
}

internal enum class CarLifeAudioStream(
    val channel: Int,
) {
    MEDIA(CarLifeChannel.MEDIA),
    TTS(CarLifeChannel.TTS),
    VOICE_RECOGNITION(CarLifeChannel.VOICE_RECOGNITION),
    ;

    companion object {
        fun fromChannel(channel: Int): CarLifeAudioStream? =
            entries.firstOrNull { it.channel == channel }
    }
}

internal interface CarLifeAudioRenderer : Closeable {
    fun configure(stream: CarLifeAudioStream, config: CarLifeAudioConfig)
    fun write(stream: CarLifeAudioStream, pcm: ByteArray)
    fun pause(stream: CarLifeAudioStream)
    fun resume(stream: CarLifeAudioStream)
    fun stop(stream: CarLifeAudioStream)
}

internal object NoOpCarLifeAudioRenderer : CarLifeAudioRenderer {
    override fun configure(stream: CarLifeAudioStream, config: CarLifeAudioConfig) = Unit
    override fun write(stream: CarLifeAudioStream, pcm: ByteArray) = Unit
    override fun pause(stream: CarLifeAudioStream) = Unit
    override fun resume(stream: CarLifeAudioStream) = Unit
    override fun stop(stream: CarLifeAudioStream) = Unit
    override fun close() = Unit
}

internal fun carLifeAudioFocusGain(
    stream: CarLifeAudioStream,
    isGkui: Boolean,
    navigationDuckingEnabled: Boolean,
): Int? = when (stream) {
    CarLifeAudioStream.MEDIA -> null
    CarLifeAudioStream.TTS ->
        navigationMixingStyle(isGkui, navigationDuckingEnabled).focusGain?.platformValue
    CarLifeAudioStream.VOICE_RECOGNITION -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
}

internal class AndroidCarLifeAudioRenderer(
    private val context: Context,
    private val mediaStreamType: Int,
    private val navigationStreamType: Int,
    private val assistantStreamType: Int,
    private val isGkui: Boolean,
    private val navigationDuckingEnabled: Boolean,
) : CarLifeAudioRenderer {
    private val outputs = ConcurrentHashMap<CarLifeAudioStream, PcmOutput>()

    override fun configure(stream: CarLifeAudioStream, config: CarLifeAudioConfig) {
        require(config.sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE) {
            "Unsupported CarLife sample rate ${config.sampleRate}"
        }
        val output = PcmOutput(
            context = context,
            name = stream.name.lowercase(),
            streamType = when (stream) {
                CarLifeAudioStream.MEDIA -> mediaStreamType
                CarLifeAudioStream.TTS -> navigationStreamType
                CarLifeAudioStream.VOICE_RECOGNITION -> assistantStreamType
            },
            focusGain = carLifeAudioFocusGain(stream, isGkui, navigationDuckingEnabled),
            config = config,
        )
        outputs.put(stream, output)?.close()
        output.start()
    }

    override fun write(stream: CarLifeAudioStream, pcm: ByteArray) {
        if (pcm.isNotEmpty()) outputs[stream]?.submit(pcm)
    }

    override fun pause(stream: CarLifeAudioStream) {
        outputs[stream]?.pause()
    }

    override fun resume(stream: CarLifeAudioStream) {
        outputs[stream]?.resume()
    }

    override fun stop(stream: CarLifeAudioStream) {
        outputs.remove(stream)?.close()
    }

    override fun close() {
        outputs.values.forEach(PcmOutput::close)
        outputs.clear()
    }

    private class PcmOutput(
        context: Context,
        private val name: String,
        private val streamType: Int,
        private val focusGain: Int?,
        config: CarLifeAudioConfig,
    ) : Closeable {
        private val audioManager =
            context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val focusListener = AudioManager.OnAudioFocusChangeListener {}
        private val queue = ArrayBlockingQueue<ByteArray>(MAX_QUEUED_CHUNKS)
        private val running = AtomicBoolean(true)
        private val paused = AtomicBoolean(false)
        private val track: AudioTrack
        private val worker: Thread

        init {
            val channelMask = if (config.channelCount == 1) {
                AudioFormat.CHANNEL_OUT_MONO
            } else {
                AudioFormat.CHANNEL_OUT_STEREO
            }
            val minimum = AudioTrack.getMinBufferSize(
                config.sampleRate,
                channelMask,
                config.androidEncoding,
            )
            check(minimum > 0) {
                "AudioTrack buffer unavailable rate=${config.sampleRate} channels=${config.channelCount}"
            }
            @Suppress("DEPRECATION")
            track = AudioTrack(
                streamType,
                config.sampleRate,
                channelMask,
                config.androidEncoding,
                maxOf(minimum * 2, MIN_TRACK_BUFFER_BYTES),
                AudioTrack.MODE_STREAM,
            )
            check(track.state == AudioTrack.STATE_INITIALIZED) {
                "AudioTrack initialization failed for $name"
            }
            worker = Thread(::run, "carlife-audio-$name").apply { isDaemon = true }
        }

        fun start() {
            worker.start()
        }

        fun submit(pcm: ByteArray) {
            if (!queue.offer(pcm)) {
                queue.poll()
                queue.offer(pcm)
                Log.w(TAG, "Dropping oldest $name PCM chunk to bound latency")
            }
        }

        fun pause() {
            paused.set(true)
            runCatching { track.pause() }
        }

        fun resume() {
            paused.set(false)
            runCatching { track.play() }
        }

        override fun close() {
            if (!running.compareAndSet(true, false)) return
            worker.interrupt()
        }

        private fun run() {
            try {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                requestFocus()
                track.play()
                while (running.get()) {
                    if (paused.get()) {
                        Thread.sleep(PAUSE_POLL_MILLIS)
                        continue
                    }
                    val pcm = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                    var offset = 0
                    while (offset < pcm.size && running.get()) {
                        val written = track.write(pcm, offset, pcm.size - offset)
                        if (written <= 0) {
                            Log.w(TAG, "AudioTrack write failed stream=$name result=$written")
                            break
                        }
                        offset += written
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (error: Throwable) {
                if (running.get()) Log.e(TAG, "PCM output failed stream=$name", error)
            } finally {
                runCatching { track.stop() }
                track.release()
                abandonFocus()
            }
        }

        @Suppress("DEPRECATION")
        private fun requestFocus() {
            val gain = focusGain ?: return
            audioManager.requestAudioFocus(focusListener, streamType, gain)
        }

        @Suppress("DEPRECATION")
        private fun abandonFocus() {
            if (focusGain != null) audioManager.abandonAudioFocus(focusListener)
        }
    }

    private companion object {
        const val TAG = "CarLifeAudio"
        const val MIN_SAMPLE_RATE = 8_000
        const val MAX_SAMPLE_RATE = 192_000
        const val MAX_QUEUED_CHUNKS = 64
        const val MIN_TRACK_BUFFER_BYTES = 16 * 1024
        const val POLL_MILLIS = 100L
        const val PAUSE_POLL_MILLIS = 20L
    }
}
