package com.geekplay.protocol.carlife

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import android.util.Log
import com.geekplay.media.MainMediaAudioBuffer
import com.geekplay.media.AudioTrackMetrics
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val AUDIO_PREBUFFER_MILLIS = 60L
private const val MIN_AUDIO_TRACK_BUFFER_BYTES = 16 * 1024

private val CarLifeAudioConfig.channelCount: Int
    get() = when (channelConfig) {
        1, AudioFormat.CHANNEL_OUT_MONO -> 1
        2, AudioFormat.CHANNEL_OUT_STEREO -> 2
        else -> throw CarLifeProtocolException(
            "Unsupported CarLife audio channel config $channelConfig",
        )
    }

private val CarLifeAudioConfig.androidEncoding: Int
    get() = when (sampleFormat) {
        8, AudioFormat.ENCODING_PCM_8BIT -> AudioFormat.ENCODING_PCM_8BIT
        16, AudioFormat.ENCODING_PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
        else -> throw CarLifeProtocolException(
            "Unsupported CarLife PCM sample format $sampleFormat",
        )
    }

private val CarLifeAudioConfig.encodingLabel: String
    get() = when (androidEncoding) {
        AudioFormat.ENCODING_PCM_8BIT -> "pcm8"
        AudioFormat.ENCODING_PCM_16BIT -> "pcm16"
        else -> "unknown"
    }

private fun playStateLabel(state: Int): String = when (state) {
    AudioTrack.PLAYSTATE_PLAYING -> "playing"
    AudioTrack.PLAYSTATE_PAUSED -> "paused"
    AudioTrack.PLAYSTATE_STOPPED -> "stopped"
    else -> state.toString()
}

private fun audioModeLabel(mode: Int): String = when (mode) {
    AudioManager.MODE_NORMAL -> "normal"
    AudioManager.MODE_RINGTONE -> "ringtone"
    AudioManager.MODE_IN_CALL -> "in_call"
    AudioManager.MODE_IN_COMMUNICATION -> "in_communication"
    else -> mode.toString()
}

internal fun CarLifeAudioConfig.outputChannelCount(downmixToMono: Boolean): Int =
    if (downmixToMono && channelCount == 2) 1 else channelCount

internal fun CarLifeAudioConfig.outputBytesPerFrame(downmixToMono: Boolean): Int =
    bytesPerFrame / channelCount * outputChannelCount(downmixToMono)

private val CarLifeAudioConfig.bytesPerFrame: Int
    get() = channelCount * when (androidEncoding) {
        AudioFormat.ENCODING_PCM_8BIT -> 1
        AudioFormat.ENCODING_PCM_16BIT -> 2
        else -> error("Unsupported CarLife PCM encoding $androidEncoding")
    }

internal fun carLifeAudioPrebufferBytes(
    config: CarLifeAudioConfig,
    trackBufferBytes: Int,
    durationMs: Int = AUDIO_PREBUFFER_MILLIS.toInt(),
    frameBytes: Int = config.bytesPerFrame,
): Int {
    require(trackBufferBytes > 0)
    require(durationMs > 0)
    val target =
        config.sampleRate.toLong() * frameBytes * durationMs / 1_000L
    val bounded = minOf(target, trackBufferBytes.toLong() * 3L / 4L)
    return bounded
        .coerceAtLeast(frameBytes.toLong())
        .coerceAtMost(Int.MAX_VALUE.toLong())
        .toInt()
}

internal fun carLifeAudioTrackBufferBytes(
    config: CarLifeAudioConfig,
    minimumBufferBytes: Int,
    durationMs: Int,
    frameBytes: Int = config.bytesPerFrame,
): Int {
    require(minimumBufferBytes > 0)
    require(durationMs > 0)
    val target = config.sampleRate.toLong() * frameBytes * durationMs / 1_000L
    val capacityForPrebuffer = (target * 4L + 2L) / 3L
    return maxOf(
        minimumBufferBytes.toLong() * 2L,
        MIN_AUDIO_TRACK_BUFFER_BYTES.toLong(),
        capacityForPrebuffer,
    ).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

internal fun carLifeAudioWriteSize(
    remainingChunkBytes: Int,
    playbackReady: Boolean,
    bufferedBytes: Int,
    prebufferBytes: Int,
): Int {
    require(remainingChunkBytes > 0)
    require(bufferedBytes >= 0)
    require(prebufferBytes > 0)
    if (playbackReady) return remainingChunkBytes
    return minOf(
        remainingChunkBytes,
        (prebufferBytes - bufferedBytes).coerceAtLeast(1),
    )
}

internal class CarLifeAudioRebufferGate(
    private val reliableUnderrunCount: Boolean,
    initialUnderruns: Int,
    private val emptyPollLimit: Int = EMPTY_POLL_REBUFFER_LIMIT,
) {
    private var previousUnderruns = initialUnderruns
    private var consecutiveEmptyPolls = 0

    init {
        require(emptyPollLimit > 0)
    }

    fun observe(
        pcmAvailable: Boolean,
        playbackReady: Boolean,
        underruns: Int,
    ): Boolean {
        if (!playbackReady) {
            if (pcmAvailable) consecutiveEmptyPolls = 0
            previousUnderruns = maxOf(previousUnderruns, underruns)
            return false
        }
        if (reliableUnderrunCount) {
            val increased = underruns > previousUnderruns
            previousUnderruns = maxOf(previousUnderruns, underruns)
            return increased
        }
        if (pcmAvailable) {
            consecutiveEmptyPolls = 0
            return false
        }
        consecutiveEmptyPolls++
        return consecutiveEmptyPolls >= emptyPollLimit
    }
}

internal class CarLifePcmQueue(
    private val maximumChunks: Int,
    private val maximumBytes: Int,
) : Closeable {
    private val chunks = ArrayDeque<ByteArray>()
    private var bytes = 0
    private var closed = false

    init {
        require(maximumChunks > 0)
        require(maximumBytes > 0)
    }

    @Synchronized
    fun submit(pcm: ByteArray): Int {
        if (closed || pcm.isEmpty()) return 0
        var dropped = 0
        while (
            chunks.isNotEmpty() &&
            (chunks.size >= maximumChunks || bytes + pcm.size > maximumBytes)
        ) {
            bytes -= chunks.removeFirst().size
            dropped++
        }
        chunks.addLast(pcm)
        bytes += pcm.size
        (this as java.lang.Object).notifyAll()
        return dropped
    }

    @Synchronized
    fun poll(timeoutMillis: Long): ByteArray? {
        require(timeoutMillis >= 0)
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (!closed && chunks.isEmpty()) {
            if (timeoutMillis == 0L) return null
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) return null
            try {
                (this as java.lang.Object).wait(
                    TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L),
                )
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        val pcm = chunks.pollFirst() ?: return null
        bytes -= pcm.size
        return pcm
    }

    @Synchronized
    fun queuedBytes(): Int = bytes

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        chunks.clear()
        bytes = 0
        (this as java.lang.Object).notifyAll()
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
    navigationAudioOutputPlan: NavigationAudioOutputPlan,
    assistantRequestsFocus: Boolean = false,
): Int? = when (stream) {
    CarLifeAudioStream.MEDIA -> null
    CarLifeAudioStream.TTS -> navigationAudioOutputPlan.focusGain?.platformValue
    CarLifeAudioStream.VOICE_RECOGNITION -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT.takeIf { assistantRequestsFocus }
}

internal class AndroidCarLifeAudioRenderer(
    private val context: Context,
    private val mainMediaAudioBufferDurationMs: Int =
        MainMediaAudioBuffer.DEFAULT_DURATION_MS,
    private var audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    private var navigationAudioOutputPlan: NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = null,
        ),
    private val diagnostics: (String) -> Unit = {},
    private val statsIntervalNanos: Long = STATS_INTERVAL_NANOS,
) : CarLifeAudioRenderer {
    private fun resolvedNavigationPlan(plan: NavigationAudioOutputPlan) = plan.withRoute(audioOutputs.navigation)

    private val outputs = ConcurrentHashMap<CarLifeAudioStream, PcmOutput>()
    private var mediaMetricsMonitor: MediaMetricsMonitor? = null

    fun diagnostics(video: com.geekplay.media.ProjectionMediaEvidence): com.geekplay.media.ProjectionMediaEvidence {
        val media = outputs[CarLifeAudioStream.MEDIA]
        val navigation = outputs[CarLifeAudioStream.TTS]
        return video.copy(
            mediaObserved = media?.observed == true,
            navigationObserved = navigation?.observed == true,
            mediaChannel = media?.diagnosticChannel,
            navigationChannel = navigation?.diagnosticChannel,
            navigationFocusHeld = navigation?.diagnosticFocus,
            mediaUnderruns = media?.diagnosticUnderruns(),
        )
    }

    @Synchronized
    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        mediaMetricsMonitor = monitor
        outputs[CarLifeAudioStream.MEDIA]?.setMediaMetricsMonitor(monitor)
    }

    @Synchronized
    fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan) {
        val resolved = resolvedNavigationPlan(plan)
        require(resolved.streamType == resolvedNavigationPlan(navigationAudioOutputPlan).streamType) { "Audio route changes need a new renderer" }
        if (plan == navigationAudioOutputPlan) return
        navigationAudioOutputPlan = plan
        outputs[CarLifeAudioStream.TTS]?.updateFocus(resolved.focusGain?.platformValue)
    }

    @Synchronized
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings) {
        require(audioOutputs.hasSameOutputFormat(settings)) { "Audio route changes need a new renderer" }
        audioOutputs = settings
        outputs[CarLifeAudioStream.TTS]?.updateFocus(resolvedNavigationPlan(navigationAudioOutputPlan).focusGain?.platformValue)
        outputs[CarLifeAudioStream.VOICE_RECOGNITION]?.updateFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT.takeIf { settings.assistant.requestFocus })
    }

    @Synchronized
    override fun configure(stream: CarLifeAudioStream, config: CarLifeAudioConfig) {
        require(config.sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE) {
            "Unsupported CarLife sample rate ${config.sampleRate}"
        }
        val output = PcmOutput(
            context = context,
            name = stream.name.lowercase(),
            streamType = when (stream) {
                CarLifeAudioStream.MEDIA -> audioOutputs.media ?: AudioManager.STREAM_MUSIC
                CarLifeAudioStream.TTS -> resolvedNavigationPlan(navigationAudioOutputPlan).streamType
                CarLifeAudioStream.VOICE_RECOGNITION -> audioOutputs.assistant.channel ?: AudioManager.STREAM_MUSIC
            },
            focusGain = carLifeAudioFocusGain(stream, resolvedNavigationPlan(navigationAudioOutputPlan), audioOutputs.assistant.requestFocus),
            config = config,
            downmixRequested = audioOutputs.downmixToMono,
            prebufferDurationMs =
                if (stream == CarLifeAudioStream.MEDIA) {
                    mainMediaAudioBufferDurationMs
                } else {
                    AUDIO_PREBUFFER_MILLIS.toInt()
                },
            metrics = if (stream == CarLifeAudioStream.MEDIA) {
                AudioTrackMetrics(config.sampleRate, config.outputBytesPerFrame(downmixToMono = audioOutputs.downmixToMono))
            } else {
                null
            },
            monitor = if (stream == CarLifeAudioStream.MEDIA) mediaMetricsMonitor else null,
            diagnostics = diagnostics,
            statsIntervalNanos = statsIntervalNanos,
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
        private var focusGain: Int?,
        config: CarLifeAudioConfig,
        downmixRequested: Boolean,
        prebufferDurationMs: Int,
        private val metrics: AudioTrackMetrics?,
        monitor: MediaMetricsMonitor?,
        private val diagnostics: (String) -> Unit,
        private val statsIntervalNanos: Long,
    ) : Closeable {
        private val audioManager =
            context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        @Volatile private var focusHeld = false
        private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
            diagnostic("[CL] [AUDIO] focus stream=$name change=$change")
        }
        @Volatile var observed = false
            private set
        private val running = AtomicBoolean(true)
        private val paused = AtomicBoolean(false)
        private val playbackReady = AtomicBoolean(false)
        private val track: AudioTrack
        private val trackBufferBytes: Int
        private val prebufferBytes: Int
        private val sampleRate = config.sampleRate
        private val downmixToMono = downmixRequested && config.channelCount == 2
        private val outputBytesPerFrame = config.outputBytesPerFrame(downmixToMono)
        private val inputBytesPerFrame = config.bytesPerFrame
        private val inputIsPcm16 = config.androidEncoding == AudioFormat.ENCODING_PCM_16BIT
        private var downmixCarry = ByteArray(0)
        private val queue: CarLifePcmQueue
        private val droppedChunks = AtomicInteger()
        private val worker: Thread
        @Volatile private var mediaMetricsMonitor = monitor

        val diagnosticChannel: Int get() = streamType
        val diagnosticFocus: Boolean get() = focusHeld
        fun diagnosticUnderruns(): Int? = if (running.get() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { track.underrunCount }.getOrNull()
        } else null

        fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
            mediaMetricsMonitor = monitor
        }

        init {
            require(statsIntervalNanos > 0) { "statsIntervalNanos must be positive" }
            val channelMask = if (config.outputChannelCount(downmixToMono) == 1) {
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
            val requestedTrackBufferBytes = carLifeAudioTrackBufferBytes(
                config = config,
                minimumBufferBytes = minimum,
                durationMs = prebufferDurationMs,
                frameBytes = outputBytesPerFrame,
            )
            track = AudioTrack(
                streamType,
                config.sampleRate,
                channelMask,
                config.androidEncoding,
                requestedTrackBufferBytes,
                AudioTrack.MODE_STREAM,
            )
            check(track.state == AudioTrack.STATE_INITIALIZED) {
                "AudioTrack initialization failed for $name"
            }
            trackBufferBytes =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching {
                        track.bufferSizeInFrames * outputBytesPerFrame
                    }.getOrDefault(requestedTrackBufferBytes)
                } else {
                    requestedTrackBufferBytes
                }.takeIf { it > 0 } ?: requestedTrackBufferBytes
            prebufferBytes = carLifeAudioPrebufferBytes(
                config = config,
                trackBufferBytes = trackBufferBytes,
                durationMs = prebufferDurationMs,
                frameBytes = outputBytesPerFrame,
            )
            queue = CarLifePcmQueue(
                maximumChunks = MAX_QUEUED_CHUNKS,
                maximumBytes = (trackBufferBytes.toLong() + prebufferBytes)
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                    .toInt(),
            )
            val trackBufferMs =
                trackBufferBytes.toLong() * 1_000L / (sampleRate.toLong() * outputBytesPerFrame)
            val prebufferMs =
                prebufferBytes.toLong() * 1_000L / (sampleRate.toLong() * outputBytesPerFrame)
            diagnostic(
                "[CL] [AUDIO] cfg stream=$name rate=$sampleRate " +
                    "ch=${config.channelCount}->${config.outputChannelCount(downmixToMono)} " +
                    "${config.encodingLabel} track=${trackBufferMs}ms pre=${prebufferMs}ms " +
                    "underrun=${Build.VERSION.SDK_INT >= Build.VERSION_CODES.N}",
            )
            worker = Thread(::run, "carlife-audio-$name").apply { isDaemon = true }
        }

        fun start() {
            worker.start()
        }

        fun submit(pcm: ByteArray) {
            observed = true
            val dropped = queue.submit(if (downmixToMono) downmix(pcm) else pcm)
            if (dropped > 0) {
                val total = droppedChunks.addAndGet(dropped)
                if (total == dropped || total / DROP_LOG_INTERVAL !=
                    (total - dropped) / DROP_LOG_INTERVAL
                ) {
                    Log.w(
                        TAG,
                        "Dropped $total oldest $name PCM chunks to bound latency",
                    )
                }
            }
        }

        fun pause() {
            paused.set(true)
            runCatching { track.pause() }
        }

        fun resume() {
            paused.set(false)
            if (playbackReady.get()) runCatching { track.play() }
        }

        /** Averages interleaved stereo into mono; a trailing partial frame is carried to the next chunk. */
        private fun downmix(pcm: ByteArray): ByteArray {
            val input = if (downmixCarry.isEmpty()) {
                pcm
            } else {
                ByteArray(downmixCarry.size + pcm.size).also {
                    downmixCarry.copyInto(it)
                    pcm.copyInto(it, downmixCarry.size)
                }
            }
            downmixCarry = ByteArray(0)
            val frameBytes = inputBytesPerFrame
            val frames = input.size / frameBytes
            val consumed = frames * frameBytes
            if (consumed < input.size) downmixCarry = input.copyOfRange(consumed, input.size)
            val output = ByteArray(frames * outputBytesPerFrame)
            val wide = inputIsPcm16
            for (frame in 0 until frames) {
                val source = frame * frameBytes
                val target = frame * outputBytesPerFrame
                if (wide) {
                    val mixed = (pcm16(input, source) + pcm16(input, source + 2)) / 2
                    output[target] = mixed.toByte()
                    output[target + 1] = (mixed shr 8).toByte()
                } else {
                    output[target] = (((input[source].toInt() and 0xff) + (input[source + 1].toInt() and 0xff)) / 2).toByte()
                }
            }
            return output
        }

        private fun pcm16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)

        override fun close() {
            if (!running.compareAndSet(true, false)) return
            queue.close()
            worker.interrupt()
        }

        private fun run() {
            try {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                requestFocus()
                var bufferedBytes = 0
                var hasStarted = false
                var rebufferCount = 0
                var statsStartedNs = System.nanoTime()
                var previousUnderruns = underrunCount()
                val rebufferGate = CarLifeAudioRebufferGate(
                    reliableUnderrunCount = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N,
                    initialUnderruns = previousUnderruns,
                )
                while (running.get()) {
                    if (paused.get()) {
                        Thread.sleep(PAUSE_POLL_MILLIS)
                        continue
                    }
                    val pcm = queue.poll(POLL_MILLIS)
                    if (
                        rebufferGate.observe(
                            pcmAvailable = pcm != null,
                            playbackReady = playbackReady.get(),
                            underruns = underrunCount(),
                        ) &&
                        playbackReady.compareAndSet(true, false)
                    ) {
                        runCatching { track.pause() }
                        runCatching { track.flush() }
                        metrics?.reset()
                        bufferedBytes = 0
                        if (hasStarted) rebufferCount++
                    }
                    if (pcm == null) {
                        logStatsIfDue(
                            statsStartedNs = statsStartedNs,
                            previousUnderruns = previousUnderruns,
                            rebufferCount = rebufferCount,
                        )?.let { stats ->
                            statsStartedNs = stats.nowNs
                            previousUnderruns = stats.underruns
                            rebufferCount = 0
                        }
                        continue
                    }
                    var offset = 0
                    while (offset < pcm.size && running.get()) {
                        val writeBytes = carLifeAudioWriteSize(
                            remainingChunkBytes = pcm.size - offset,
                            playbackReady = playbackReady.get(),
                            bufferedBytes = bufferedBytes,
                            prebufferBytes = prebufferBytes,
                        )
                        val written = track.write(pcm, offset, writeBytes)
                        if (written < 0) {
                            Log.w(TAG, "AudioTrack write failed stream=$name result=$written")
                            diagnostic("[CL] [AUDIO] write_failed stream=$name result=$written")
                            break
                        }
                        if (written == 0) {
                            Thread.sleep(ZERO_WRITE_RETRY_MILLIS)
                            continue
                        }
                        offset += written
                        metrics?.let { accounting ->
                            accounting.written(written)
                            mediaMetricsMonitor?.let { accounting.record(it, track, playbackReady.get()) }
                        }
                        if (!playbackReady.get()) bufferedBytes += written
                        if (
                            !playbackReady.get() &&
                            bufferedBytes >= prebufferBytes &&
                            playbackReady.compareAndSet(false, true)
                        ) {
                            hasStarted = true
                            if (!paused.get()) track.play()
                        }
                    }
                    logStatsIfDue(
                        statsStartedNs = statsStartedNs,
                        previousUnderruns = previousUnderruns,
                        rebufferCount = rebufferCount,
                    )?.let { stats ->
                        statsStartedNs = stats.nowNs
                        previousUnderruns = stats.underruns
                        rebufferCount = 0
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (error: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "PCM output failed stream=$name", error)
                    diagnostic(
                        "[CL] [AUDIO] failed stream=$name " +
                            "error=${error.javaClass.simpleName}: ${error.message}",
                    )
                }
            } finally {
                runCatching { track.stop() }
                track.release()
                abandonFocus()
            }
        }

        private fun underrunCount(): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                track.underrunCount
            } else {
                0
            }

        private fun logStatsIfDue(
            statsStartedNs: Long,
            previousUnderruns: Int,
            rebufferCount: Int,
        ): AudioStats? {
            val now = System.nanoTime()
            if (now - statsStartedNs < statsIntervalNanos) return null
            val underruns = underrunCount()
            val underrunDelta = (underruns - previousUnderruns).coerceAtLeast(0)
            val headFrames = runCatching { track.playbackHeadPosition }.getOrNull()
            val headMs = headFrames?.let { it.toLong() * 1_000L / sampleRate }
            val playState = runCatching { track.playState }.getOrNull()
                ?.let(::playStateLabel) ?: "unknown"
            val underrun = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                underrunDelta.toString()
            } else {
                "-"
            }
            val line =
                "stream=$name q=${queue.queuedBytes()} drop=${droppedChunks.get()} " +
                    "re=$rebufferCount ur=$underrun head=${headMs ?: "?"}ms " +
                    "play=$playState " +
                    audioRouteSummary()
            Log.i(
                TAG,
                line,
            )
            diagnostic("[CL] [AUDIO] stat $line")
            return AudioStats(now, underruns)
        }

        private fun diagnostic(message: String) {
            runCatching { diagnostics(message) }
        }

        @Suppress("DEPRECATION")
        private fun audioRouteSummary(): String {
            val a2dp = runCatching { audioManager.isBluetoothA2dpOn }.getOrNull()
            val sco = runCatching { audioManager.isBluetoothScoOn }.getOrNull()
            val mode = runCatching { audioManager.mode }.getOrNull()
            return "a2dp=${a2dp ?: "?"} sco=${sco ?: "?"} " +
                "mode=${mode?.let(::audioModeLabel) ?: "?"}"
        }

        @Synchronized
        fun updateFocus(gain: Int?) {
            if (focusGain == gain) return
            abandonFocus()
            focusGain = gain
            if (running.get()) requestFocus()
        }

        @Synchronized
        @Suppress("DEPRECATION")
        private fun requestFocus() {
            val gain = focusGain ?: return
            if (focusHeld || !running.get()) return
            val granted =
                audioManager.requestAudioFocus(focusListener, streamType, gain) ==
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            focusHeld = granted
            if (!granted) {
                diagnostic("[CL] [AUDIO] focus_req stream=$name gain=$gain granted=false")
            }
        }

        @Synchronized
        @Suppress("DEPRECATION")
        private fun abandonFocus() {
            if (focusHeld) audioManager.abandonAudioFocus(focusListener)
            focusHeld = false
        }

        private data class AudioStats(
            val nowNs: Long,
            val underruns: Int,
        )
    }

    private companion object {
        const val TAG = "CarLifeAudio"
        const val MIN_SAMPLE_RATE = 8_000
        const val MAX_SAMPLE_RATE = 192_000
        const val MAX_QUEUED_CHUNKS = 64
        const val POLL_MILLIS = 40L
        const val PAUSE_POLL_MILLIS = 20L
        const val ZERO_WRITE_RETRY_MILLIS = 2L
        const val DROP_LOG_INTERVAL = 64
        val STATS_INTERVAL_NANOS: Long = TimeUnit.SECONDS.toNanos(5)
    }
}

private const val EMPTY_POLL_REBUFFER_LIMIT = 3
