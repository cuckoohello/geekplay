package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioFormat
import com.shilapi.xcertplay.airplay.AudioStreamId
import com.shilapi.xcertplay.airplay.MediaSink
import com.shilapi.xcertplay.airplay.MicrophoneConfig
import com.shilapi.xcertplay.airplay.VideoCodec
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android rendering backend for the CarPlay media engine. Video frames are
 * decoded with MediaCodec onto a Surface; audio streams are decoded to PCM and
 * played through AudioTrack. Call [close] when the session tears down.
 */
class AndroidMediaSink(
    surface: Surface? = null,
    videoWidth: Int = 1280,
    videoHeight: Int = 720,
    private val preferSoftwareHevcDecoder: Boolean = false,
    private val advancedAudioChannelMapping: Boolean = false,
    mediaAudioStreamType: Int = AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
    phoneAudioStreamType: Int = AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
    assistantAudioStreamType: Int = AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
    navigationAudioStreamType: Int = NavigationAudioRoute.DEFAULT_STREAM_TYPE,
    onScreenStreamActiveChanged: ((Int, Boolean) -> Unit)? = null,
    onAudioStreamActiveChanged: ((Int, Boolean) -> Unit)? = null,
    appContext: Context? = null,
    mediaMetricsMonitor: MediaMetricsMonitor? = null,
    audioDiagnostic: ((String) -> Unit)? = null,
    private val mainMediaAudioBufferDurationMs: Int = MainMediaAudioBuffer.DEFAULT_DURATION_MS,
    private val audioRouteDiagnostic: ((AudioRouteDiagnosticEvent) -> Unit)? = null,
    private val videoPacingDelayMillis: Int = 0,
) : MediaSink {
    @Volatile private var videoWidth = videoWidth
    @Volatile private var videoHeight = videoHeight
    @Volatile private var mediaMetricsMonitor = mediaMetricsMonitor
    @Volatile private var audioDiagnostic = audioDiagnostic
    private val appContext = appContext?.applicationContext ?: appContext
    private val audioFocus = AudioFocusCoordinator(
        context = this.appContext,
        report = { message -> this.audioDiagnostic?.invoke(message) },
    )
    private val mediaAudioStreamType = AudioOutputRoute.sanitize(
        mediaAudioStreamType,
        AudioOutputRoute.DEFAULT_MEDIA_STREAM_TYPE,
    )
    private val phoneAudioStreamType = AudioOutputRoute.sanitize(
        phoneAudioStreamType,
        AudioOutputRoute.DEFAULT_PHONE_STREAM_TYPE,
    )
    private val assistantAudioStreamType = AudioOutputRoute.sanitize(
        assistantAudioStreamType,
        AudioOutputRoute.DEFAULT_ASSISTANT_STREAM_TYPE,
    )
    private var closed = false
    private val screenStateLock = Any()
    private val activeScreenTypes = mutableSetOf<Int>()
    private val audioStreamState = AudioStreamActivityState(onAudioStreamActiveChanged)
    private val navigationAudioStreamType = NavigationAudioRoute.sanitize(navigationAudioStreamType)
    private val defaultSurface = surface
    @Volatile private var screenStreamActiveChanged = onScreenStreamActiveChanged
    private val surfaces = ConcurrentHashMap<Int, Surface>()
    private val videoDecoders = ConcurrentHashMap<Int, VideoDecoder>()
    private val audioRenderers = ConcurrentHashMap<AudioStreamId, AudioRenderer>()
    private val microphoneUplinks = ConcurrentHashMap<AudioStreamId, MicrophoneUplink>()
    private val pendingVideoCodec = ConcurrentHashMap<Int, VideoCodec>()
    private val videoRecoveryHandlers = ConcurrentHashMap<Int, () -> Unit>()
    private val videoDiagnosticHandlers = ConcurrentHashMap<Int, (String) -> Unit>()
    private val recoveryPending = AtomicBoolean(false)
    private val recoveryExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "carplay-video-recovery").apply { isDaemon = true }
    }

    override fun setVideoRecoveryHandler(type: Int, handler: () -> Unit) {
        videoRecoveryHandlers[type] = handler
    }

    override fun setVideoDiagnosticHandler(type: Int, handler: (String) -> Unit) {
        videoDiagnosticHandlers[type] = handler
    }

    private fun requestVideoRecovery(type: Int) {
        if (!recoveryPending.compareAndSet(false, true)) return
        try {
            recoveryExecutor.execute {
                try { videoRecoveryHandlers[type]?.invoke() }
                catch (error: Exception) { Log.w("xcertplay-usb", "Video keyframe request failed", error) }
                finally { recoveryPending.set(false) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { recoveryPending.set(false) }
    }

    fun setSurface(type: Int, surface: Surface) {
        surfaces[type] = surface
        videoDecoders[type]?.setSurface(surface)
    }

    fun clearSurface(type: Int, surface: Surface) {
        if (surfaces.remove(type, surface)) videoDecoders[type]?.setSurface(null)
    }

    fun clearSurfaceAndWait(type: Int, surface: Surface): Boolean {
        if (!surfaces.remove(type, surface)) return true
        val videoDecoder = videoDecoders[type] ?: return true
        val request = videoDecoder.requestDetach(surface)
        return videoDecoder.awaitDetach(
            request,
            System.nanoTime() + SURFACE_DETACH_WAIT_NS,
        )
    }

    fun refreshPicture(type: Int) {
        videoDecoders[type]?.refreshPicture()
    }

    @Synchronized
    fun setVideoDimensions(width: Int, height: Int) {
        require(width > 0 && height > 0) { "Video dimensions must be positive" }
        check(videoDecoders.isEmpty()) {
            "Video dimensions must be set before decoder creation"
        }
        videoWidth = width
        videoHeight = height
    }

    fun setScreenStreamActiveChangedListener(listener: ((Int, Boolean) -> Unit)?) {
        synchronized(screenStateLock) {
            screenStreamActiveChanged = listener
            activeScreenTypes.forEach { listener?.invoke(it, true) }
        }
    }

    fun setAudioStreamActiveChangedListener(listener: ((Int, Boolean) -> Unit)?) =
        audioStreamState.setListener(listener)

    @Synchronized
    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        mediaMetricsMonitor = monitor
        videoDecoders.values.forEach { it.mediaMetricsMonitor = monitor }
        audioRenderers.values.forEach { it.mediaMetricsMonitor = monitor }
    }

    fun setAudioDiagnostic(listener: ((String) -> Unit)?) {
        audioDiagnostic = listener
    }

    override fun onVideoCodec(type: Int, codec: VideoCodec) {
        pendingVideoCodec[type] = codec
    }

    override fun wantsVideoTimestamps(type: Int): Boolean =
        type == MAIN_SCREEN_TYPE && videoPacingDelayMillis > 0

    override fun onVideoConfig(type: Int, codecData: ByteArray) {
        val codec = pendingVideoCodec[type] ?: VideoCodec.H264
        videoDecoder(type).configure(codec, codecData)
    }

    override fun onVideoFrame(type: Int, naluBytes: ByteArray) {
        videoDecoder(type).submit(naluBytes)
    }

    override fun onVideoFrame(
        type: Int,
        naluBytes: ByteArray,
        senderNanos: Long,
        arrivalNanos: Long,
    ) {
        videoDecoder(type).submit(naluBytes, senderNanos, arrivalNanos)
    }

    override fun onScreenStreamActive(type: Int, active: Boolean) {
        if (!active) {
            videoRecoveryHandlers.remove(type)
            videoDiagnosticHandlers.remove(type)
            videoDecoders.remove(type)?.close()
            pendingVideoCodec.remove(type)
        }
        synchronized(screenStateLock) {
            if (active) activeScreenTypes.add(type) else activeScreenTypes.remove(type)
            screenStreamActiveChanged?.invoke(type, active)
        }
    }

    @Synchronized
    override fun onAudioStarted(id: AudioStreamId, format: AudioFormat, firstSample: Int) {
        if (closed) return
        audioRenderer(id, format).start()
        audioStreamState.setActive(id, true)
    }

    @Synchronized
    override fun onAudioPayload(id: AudioStreamId, format: AudioFormat, payload: ByteArray, sample: Int) {
        if (!closed) audioRenderers[id]?.submit(payload, sample)
    }

    @Synchronized
    override fun onAudioStopped(id: AudioStreamId) {
        audioRenderers.remove(id)?.close()
        audioStreamState.setActive(id, false)
    }

    @Synchronized
    override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
        if (closed) return
        val uplink = microphoneUplinks[id]
            ?: MicrophoneUplink(appContext, config).also { microphoneUplinks[id] = it }
        if (!uplink.start()) microphoneUplinks.remove(id, uplink)
    }

    @Synchronized
    override fun onMicrophoneStopped(id: AudioStreamId) {
        microphoneUplinks.remove(id)?.close()
    }

    @Synchronized
    fun close() {
        closed = true
        audioFocus.close()
        synchronized(screenStateLock) {
            activeScreenTypes.forEach { screenStreamActiveChanged?.invoke(it, false) }
            activeScreenTypes.clear()
            screenStreamActiveChanged = null
        }
        audioStreamState.close()
        videoDecoders.values.forEach(VideoDecoder::close)
        videoDecoders.clear()
        videoRecoveryHandlers.clear()
        videoDiagnosticHandlers.clear()
        recoveryExecutor.shutdownNow()
        audioRenderers.values.forEach(AudioRenderer::close)
        audioRenderers.clear()
        microphoneUplinks.values.forEach(MicrophoneUplink::close)
        microphoneUplinks.clear()
    }

    @Synchronized
    private fun videoDecoder(type: Int): VideoDecoder {
        videoDecoders[type]?.let { return it }
        return VideoDecoder(
            surfaces[type] ?: defaultSurface,
            videoWidth,
            videoHeight,
            preferSoftwareHevcDecoder,
            mediaMetricsMonitor,
            requestKeyFrame = { requestVideoRecovery(type) },
            report = { videoDiagnosticHandlers[type]?.invoke(it) },
            pacingDelayNanos =
                if (type == MAIN_SCREEN_TYPE) videoPacingDelayMillis * NANOS_PER_MILLISECOND else 0L,
        ).also { videoDecoders[type] = it }
    }

    @Synchronized
    private fun audioRenderer(id: AudioStreamId, format: AudioFormat): AudioRenderer {
        val existing = audioRenderers[id]
        if (existing?.format == format) return existing
        existing?.close()
        return AudioRenderer(
            format,
            advancedAudioChannelMapping,
            mediaAudioStreamType,
            phoneAudioStreamType,
            assistantAudioStreamType,
            navigationAudioStreamType,
            audioFocus,
            mainMediaAudioBufferDurationMs,
            mediaMetricsMonitor,
            report = { audioDiagnostic?.invoke(it) },
            routeDiagnostic = { audioRouteDiagnostic?.invoke(it) },
        ).also { audioRenderers[id] = it }
    }
}

internal class AudioStreamActivityState(
    private var listener: ((Int, Boolean) -> Unit)? = null,
) {
    private val activeStreams = mutableSetOf<AudioStreamId>()

    @Synchronized
    fun setListener(next: ((Int, Boolean) -> Unit)?) {
        listener = next
        activeStreams.map { it.type }.distinct().forEach { next?.invoke(it, true) }
    }

    @Synchronized
    fun setActive(id: AudioStreamId, active: Boolean) {
        val before = activeStreams.any { it.type == id.type }
        if (active) activeStreams.add(id) else activeStreams.remove(id)
        val after = activeStreams.any { it.type == id.type }
        if (before != after) listener?.invoke(id.type, after)
    }

    @Synchronized
    fun close() {
        activeStreams.map { it.type }.distinct().forEach { listener?.invoke(it, false) }
        activeStreams.clear()
        listener = null
    }
}

/** Serial MediaCodec video decoder: one worker owns configure and frame feeding. */
private class VideoDecoder(
    surface: Surface?,
    private val width: Int,
    private val height: Int,
    private val preferSoftwareHevcDecoder: Boolean,
    @Volatile var mediaMetricsMonitor: MediaMetricsMonitor?,
    private val requestKeyFrame: () -> Unit,
    private val report: (String) -> Unit,
    pacingDelayNanos: Long,
) : Closeable {
    private val framePacer = if (pacingDelayNanos > 0L) FramePacer() else null
    private val pacingDelay =
        if (pacingDelayNanos > 0L) PacingDelay(pacingDelayNanos) else null
    private val queuedPresentationUs = LongArray(PRESENTATION_HISTORY_SIZE)
    private val queuedArrivalNs = LongArray(PRESENTATION_HISTORY_SIZE)
    private val queuedLocalNs = LongArray(PRESENTATION_HISTORY_SIZE)
    private val queuedAtNs = LongArray(PRESENTATION_HISTORY_SIZE)
    private val queuedBeforePause = BooleanArray(PRESENTATION_HISTORY_SIZE)
    private val recentPacedSlots = IntArray(PAUSE_HELD_FRAMES) { -1 }
    private var queuedSlot = 0
    private var lastQueuedNs = 0L
    private var resumedAtNs = 0L
    private var lastQueuedLocalNs = 0L
    private var pacingWindowStartNs = System.nanoTime()
    private var pacingShown = 0
    private var pacingScheduled = 0
    private var pacingLate = 0
    private var pacingPauseHeld = 0
    private var pacingUnmapped = 0
    private val queue = VideoDecodeQueue()
    @Volatile private var running = true
    @Volatile private var decoder: MediaCodec? = null
    private var outputSurface: Surface? = surface
    private var lastConfig: VideoJob.Config? = null
    private var cachedInputBuffers: Array<ByteBuffer>? = null
    private var renderedFrameLogged = false
    private var submittedFrameLogged = false
    private var duplicateConfigLogged = false
    private val referenceChain = VideoReferenceChain()
    private var lastKeyFrameRequestNs = 0L
    private val outputBufferInfo = MediaCodec.BufferInfo()
    private val thread = Thread(::run, "carplay-video").apply { isDaemon = true; start() }

    fun configure(codec: VideoCodec, codecData: ByteArray) {
        queue.offer(VideoJob.Config(codec, codecData))
    }

    fun submit(
        nalus: ByteArray,
        senderNanos: Long = 0L,
        arrivalNanos: Long = 0L,
    ) {
        queue.offer(
            VideoJob.Frame(
                nalus = nalus,
                receivedNs = if (arrivalNanos > 0L) arrivalNanos else System.nanoTime(),
                senderNanos = senderNanos,
                arrivalNanos = arrivalNanos,
            ),
        )
    }

    fun setSurface(surface: Surface?) {
        queue.offer(VideoJob.SurfaceChanged(surface))
    }

    fun requestDetach(surface: Surface): SurfaceDetachRequest {
        check(Thread.currentThread() !== thread) {
            "Cannot wait for a surface detach from the decoder worker"
        }
        return SurfaceDetachRequest(surface).also {
            queue.offer(VideoJob.DetachSurface(it))
        }
    }

    fun awaitDetach(request: SurfaceDetachRequest, deadlineNanos: Long): Boolean =
        request.await(deadlineNanos - System.nanoTime(), thread::isAlive)

    fun refreshPicture() {
        queue.offer(VideoJob.RefreshPicture)
    }

    override fun close() {
        running = false
        thread.interrupt()
    }

    private fun run() {
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            while (running) {
                val job = queue.poll(5)
                try {
                    when (job) {
                        is VideoJob.Config -> configureDecoder(job)
                        is VideoJob.Frame -> {
                            if (System.nanoTime() - job.receivedNs > MAX_FRAME_AGE_NS) {
                                queue.discardFrames()
                                recover("video backlog exceeded 250 ms")
                            } else {
                                feed(
                                    job.nalus,
                                    job.receivedNs,
                                    localTimeOf(job),
                                )
                            }
                        }
                        is VideoJob.SurfaceChanged -> changeSurface(job.surface)
                        is VideoJob.DetachSurface -> detachSurface(job.request)
                        VideoJob.RefreshPicture -> if (decoder != null) {
                            lastKeyFrameRequestNs = System.nanoTime()
                            requestKeyFrame()
                        }
                        is VideoJob.Resync -> recover("video queue overflow")
                        null -> Unit
                    }
                    decoder?.let(::drainOutput)
                    if (referenceChain.needsKeyFrame && lastConfig != null && outputSurface != null) requestKeyFrameIfDue()
                } catch (error: Exception) {
                    if (running) Log.e(TAG, "video decoder job failed: ${job?.javaClass?.simpleName}", error)
                    if (running) report("decoder error ${error.javaClass.simpleName}; waiting for keyframe")
                    releaseDecoder()
                    referenceChain.reset()
                    requestKeyFrameIfDue()
                }
            }
        } catch (_: InterruptedException) {
            // Worker shut down.
        } finally {
            releaseDecoder()
            queue.drain().forEach { job ->
                (job as? VideoJob.DetachSurface)?.request?.complete(
                    SurfaceDetachOutcome.RELEASED,
                )
            }
        }
    }

    private fun configureDecoder(config: VideoJob.Config) {
        val previous = lastConfig
        if (
            decoder != null &&
            previous?.codec == config.codec &&
            previous.codecData.contentEquals(config.codecData)
        ) {
            if (!duplicateConfigLogged) {
                duplicateConfigLogged = true
                Log.i(TAG, "video decoder config unchanged; keeping existing decoder")
            }
            return
        }
        lastConfig = config
        duplicateConfigLogged = false
        releaseDecoder()
        referenceChain.reset()
        val surface = outputSurface ?: return
        val codec = config.codec
        val codecData = config.codecData
        val mime = if (codec == VideoCodec.H265) MediaFormat.MIMETYPE_VIDEO_HEVC
        else MediaFormat.MIMETYPE_VIDEO_AVC
        val codecSpecificData = linkedMapOf<String, ByteArray>()
        if (codec == VideoCodec.H265) {
            val csd = MediaCodecSupport.hevcCodecSpecificData(codecData)
            if (csd.isNotEmpty()) codecSpecificData["csd-0"] = csd
        } else {
            val (sps, pps) = MediaCodecSupport.avcParameterSets(codecData)
            if (sps.isNotEmpty()) codecSpecificData["csd-0"] = START_CODE + sps
            if (pps.isNotEmpty()) codecSpecificData["csd-1"] = START_CODE + pps
        }
        // DiPlay 260a5a0: some vendor AVC decoders reject tuning keys, or the entire format.
        val attempts = if (codec == VideoCodec.H264) {
            videoDecoderAttempts(softwareVideoDecoderNames(mime))
        } else {
            listOf(VideoDecoderAttempt(null, true))
        }
        val next = configureVideoDecoderWithFallback(
            attempts = attempts,
            create = { attempt ->
                attempt.codecName?.let(MediaCodec::createByCodecName) ?: createDecoder(mime)
            },
            configureAndStart = { candidate, attempt ->
                val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                    if (attempt.tuned) {
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            setInteger(MediaFormat.KEY_PRIORITY, 0)
                        }
                    }
                    codecSpecificData.forEach { (key, bytes) ->
                        setByteBuffer(key, ByteBuffer.wrap(bytes))
                    }
                }
                if (attempt.tuned && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    candidate.codecInfo.getCapabilitiesForType(mime).isFeatureSupported("low-latency")) {
                    format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                candidate.configure(format, surface, null, 0)
                candidate.start()
            },
            release = MediaCodec::release,
            onFailure = { attempt, error ->
                val details = "name=${attempt.codecName ?: "default"} tuned=${attempt.tuned} " +
                    "mime=$mime size=${width}x$height"
                Log.w(TAG, "video decoder configure rejected $details", error)
                report("decoder attempt failed $details error=${error.javaClass.simpleName}")
            },
        )
        if (next == null) {
            report("decoder configuration failed mime=$mime size=${width}x$height")
        }
        decoder = next
        cachedInputBuffers = next?.cachedInputBuffersForAndroid5()
        renderedFrameLogged = false
        submittedFrameLogged = false
        if (next != null) {
            report("decoder=${next.name} mime=$mime size=${width}x$height")
            Log.i(
                TAG,
                "video decoder configured name=${next.name} mime=$mime size=${width}x$height",
            )
        }
    }

    private fun softwareVideoDecoderNames(mime: String): List<String> = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, true) } &&
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.isSoftwareOnly
                else isLegacySoftwareVideoDecoder(it.name)
        }.map { it.name }
    } catch (error: Exception) {
        Log.w(TAG, "software video decoder discovery failed mime=$mime", error)
        emptyList()
    }

    private fun createDecoder(mime: String): MediaCodec {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            mime == MediaFormat.MIMETYPE_VIDEO_HEVC &&
            preferSoftwareHevcDecoder
        ) {
            val software = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
                !it.isEncoder && it.isSoftwareOnly && mime in it.supportedTypes
            }
            if (software != null) {
                try {
                    return MediaCodec.createByCodecName(software.name)
                } catch (error: Exception) {
                    Log.w(TAG, "software HEVC decoder unavailable name=${software.name}", error)
                }
            }
        }
        return MediaCodec.createDecoderByType(mime)
    }

    private fun changeSurface(surface: Surface?) {
        if (outputSurface === surface) return
        outputSurface = surface
        if (surface == null) {
            releaseDecoder()
            Log.i(TAG, "video decoder detached from surface")
            return
        }
        val codec = decoder
        if (codec != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                codec.setOutputSurface(surface)
                Log.i(TAG, "video decoder output surface updated")
                return
            } catch (error: Exception) {
                Log.w(TAG, "video decoder output surface update failed; reconfiguring", error)
            }
        }
        releaseDecoder()
        lastConfig?.let(::configureDecoder)
    }

    private fun detachSurface(request: SurfaceDetachRequest) {
        val outcome = surfaceDetachOutcome(outputSurface, request.surface)
        try {
            if (outcome == SurfaceDetachOutcome.RELEASED) {
                outputSurface = null
                releaseDecoder()
                referenceChain.reset()
            }
        } finally {
            request.complete(outcome)
        }
    }

    private fun localTimeOf(frame: VideoJob.Frame): Long {
        val pacer = framePacer ?: return 0L
        if (frame.senderNanos <= 0L || frame.arrivalNanos <= 0L) return 0L
        return pacer.localTime(frame.senderNanos, frame.arrivalNanos)
    }

    private fun feed(nalus: ByteArray, receivedNs: Long, localTimeNs: Long) {
        val annexB = MediaCodecSupport.toAnnexB(nalus)
        val config = lastConfig ?: return
        if (outputSurface == null) return
        if (annexB.isEmpty()) { recover("invalid video access unit"); return }
        if (!referenceChain.accepts(annexB, config.codec)) {
            requestKeyFrameIfDue()
            return
        }
        if (decoder == null) configureDecoder(config)
        val codec = decoder ?: return
        var accessUnitOffset = 0
        while (accessUnitOffset < annexB.size) {
            val index = VideoInputPump.acquire(
                running = { running }, drain = { drainOutput(codec) },
                dequeue = { codec.dequeueInputBuffer(INPUT_TIMEOUT_US) },
            )
            if (index < 0) { recover("video decoder input stalled"); return }
            val input =
                checkNotNull(codecBufferAt(cachedInputBuffers, index, codec::getInputBuffer)) {
                    "Decoder input buffer unavailable"
                }
            input.clear()
            if (!submittedFrameLogged) {
                submittedFrameLogged = true
                Log.i(
                    TAG,
                    "video decoder first input avcc=${nalus.size} annexB=${annexB.size} " +
                        "capacity=${input.capacity()} cached=${cachedInputBuffers != null}",
                )
            }
            val byteCount = writeVideoAccessUnitChunk(annexB, accessUnitOffset, input)
            if (byteCount <= 0) {
                recover("video decoder input buffer has no capacity")
                return
            }
            accessUnitOffset += byteCount
            val presentationTimeUs = receivedNs / 1000
            codec.queueInputBuffer(index, 0, byteCount, presentationTimeUs, 0)
        }
        if (pacingDelay != null) {
            rememberPresentation(
                presentationTimeUs = receivedNs / 1000,
                arrivalNs = receivedNs,
                localTimeNs = localTimeNs,
            )
        }
        referenceChain.onQueued()
        drainOutput(codec)
    }

    private fun recover(reason: String) {
        Log.w(TAG, "Video recovery: $reason; waiting for keyframe")
        report("recovery: $reason; waiting for keyframe")
        // Keep the configured hardware decoder when possible. Recreating old vendor codecs after
        // a short transport burst causes a visible multi-frame stall.
        val codec = decoder
        if (codec == null || runCatching { codec.flush() }.isFailure) releaseDecoder()
        referenceChain.reset()
        requestKeyFrameIfDue()
    }

    private fun requestKeyFrameIfDue() {
        val now = System.nanoTime()
        if (lastKeyFrameRequestNs != 0L && now - lastKeyFrameRequestNs < 1_000_000_000L) return
        lastKeyFrameRequestNs = now
        requestKeyFrame()
    }

    private fun rememberPresentation(
        presentationTimeUs: Long,
        arrivalNs: Long,
        localTimeNs: Long,
    ) {
        val nowNs = System.nanoTime()
        if (lastQueuedNs != 0L && nowNs - lastQueuedNs > STILL_GAP_NS) {
            resumedAtNs = nowNs
        }
        lastQueuedNs = nowNs
        queuedPresentationUs[queuedSlot] = presentationTimeUs
        queuedArrivalNs[queuedSlot] = arrivalNs
        queuedLocalNs[queuedSlot] = localTimeNs
        queuedAtNs[queuedSlot] = nowNs
        queuedBeforePause[queuedSlot] = false
        if (localTimeNs > 0L) {
            if (
                lastQueuedLocalNs != 0L &&
                localTimeNs - lastQueuedLocalNs > SENDER_PAUSE_NS
            ) {
                recentPacedSlots.forEach { slot ->
                    if (slot >= 0) queuedBeforePause[slot] = true
                }
            }
            lastQueuedLocalNs = localTimeNs
            recentPacedSlots.copyInto(
                recentPacedSlots,
                destinationOffset = 1,
                startIndex = 0,
                endIndex = PAUSE_HELD_FRAMES - 1,
            )
            recentPacedSlots[0] = queuedSlot
        }
        queuedSlot = (queuedSlot + 1) % queuedPresentationUs.size
    }

    private fun presentationSlot(presentationTimeUs: Long): Int {
        for (slot in queuedPresentationUs.indices) {
            if (queuedPresentationUs[slot] == presentationTimeUs) return slot
        }
        return -1
    }

    private fun drainOutput(codec: MediaCodec) {
        val info = outputBufferInfo
        while (running) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> logOutputFormat(codec.outputFormat)
                index >= 0 -> {
                    val render = outputSurface != null
                    val delay = pacingDelay
                    val monitor = mediaMetricsMonitor
                    if (!render || (delay == null && monitor == null)) {
                        codec.releaseOutputBuffer(index, render)
                    } else {
                        val nowNs = System.nanoTime()
                        val slot =
                            if (delay != null) presentationSlot(info.presentationTimeUs) else -1
                        val arrivalNs =
                            if (slot >= 0) {
                                queuedArrivalNs[slot]
                            } else {
                                info.presentationTimeUs * 1_000L
                            }
                        val localTimeNs = if (slot >= 0) queuedLocalNs[slot] else 0L
                        val heldOverGap =
                            slot >= 0 && queuedAtNs[slot] in 1 until resumedAtNs
                        val pauseHeld = slot >= 0 && queuedBeforePause[slot]
                        val targetNs = if (
                            localTimeNs > 0L && !heldOverGap && !pauseHeld
                        ) {
                            delay?.let {
                                it.onFrame(nowNs - localTimeNs)
                                localTimeNs + it.nanos
                            } ?: 0L
                        } else {
                            0L
                        }
                        val paced = targetNs > 0L
                        val scheduled = targetNs - nowNs in 1..MAX_PACING_AHEAD_NS
                        if (scheduled) {
                            codec.releaseOutputBuffer(index, targetNs)
                        } else {
                            codec.releaseOutputBuffer(index, true)
                        }
                        monitor?.recordVideoFrameRendered(
                            arrivalNs = arrivalNs,
                            renderedNs = nowNs,
                        )
                        if (delay != null) {
                            recordPacingFrame(
                                nowNs = nowNs,
                                scheduled = scheduled,
                                late = paced && targetNs <= nowNs,
                                heldOverPause = heldOverGap || pauseHeld,
                                mapped = localTimeNs > 0L,
                            )
                        }
                    }
                    if (render && !renderedFrameLogged) {
                        renderedFrameLogged = true
                        report("first frame rendered")
                        Log.i(TAG, "video decoder rendered first frame bytes=${info.size}")
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
        }
    }

    private fun recordPacingFrame(
        nowNs: Long,
        scheduled: Boolean,
        late: Boolean,
        heldOverPause: Boolean,
        mapped: Boolean,
    ) {
        val delay = pacingDelay ?: return
        pacingShown++
        when {
            heldOverPause -> pacingPauseHeld++
            !mapped -> pacingUnmapped++
            scheduled -> pacingScheduled++
            late -> pacingLate++
        }
        if (nowNs - pacingWindowStartNs < PACING_REPORT_INTERVAL_NS) return
        report(
            "pacing shown=$pacingShown scheduled=$pacingScheduled late=$pacingLate " +
                "pauseHeld=$pacingPauseHeld unmapped=$pacingUnmapped " +
                "delayMs=${delay.nanos / NANOS_PER_MILLISECOND}",
        )
        pacingWindowStartNs = nowNs
        pacingShown = 0
        pacingScheduled = 0
        pacingLate = 0
        pacingPauseHeld = 0
        pacingUnmapped = 0
    }

    private fun logOutputFormat(format: MediaFormat) {
        report("output format requested=${width}x${height} " +
            "coded=${format.intOrNull(MediaFormat.KEY_WIDTH)}x${format.intOrNull(MediaFormat.KEY_HEIGHT)} " +
            "crop=${format.intOrNull("crop-left")},${format.intOrNull("crop-top")}," +
            "${format.intOrNull("crop-right")},${format.intOrNull("crop-bottom")} " +
            "stride=${format.intOrNull(MEDIA_FORMAT_KEY_STRIDE)} " +
            "slice=${format.intOrNull(MEDIA_FORMAT_KEY_SLICE_HEIGHT)} " +
            "color=${format.intOrNull("color-standard")}/${format.intOrNull("color-range")}/${format.intOrNull("color-transfer")}")
        Log.i(
            TAG,
            "video decoder output format " +
                "size=${format.intOrNull(MediaFormat.KEY_WIDTH)}x" +
                "${format.intOrNull(MediaFormat.KEY_HEIGHT)} " +
                "stride=${format.intOrNull(MEDIA_FORMAT_KEY_STRIDE)} " +
                "slice=${format.intOrNull(MEDIA_FORMAT_KEY_SLICE_HEIGHT)} " +
                "standard=${format.intOrNull("color-standard")} " +
                "range=${format.intOrNull("color-range")} " +
                "transfer=${format.intOrNull("color-transfer")}",
        )
    }

    @Synchronized
    private fun releaseDecoder() {
        val codec = decoder
        decoder = null
        cachedInputBuffers = null
        if (codec != null) {
            try {
                codec.stop()
            } catch (_: Exception) {
                // Best effort.
            }
            try {
                codec.release()
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val MAX_INPUT_SIZE = 8 * 1024 * 1024
        const val INPUT_TIMEOUT_US = 10_000L
        const val MAX_FRAME_AGE_NS = 250_000_000L
        const val PRESENTATION_HISTORY_SIZE = 64
        const val PAUSE_HELD_FRAMES = 3
        const val STILL_GAP_NS = 500_000_000L
        const val SENDER_PAUSE_NS = 120_000_000L
        const val MAX_PACING_AHEAD_NS = 1_000_000_000L
        const val PACING_REPORT_INTERVAL_NS = 5_000_000_000L
        val START_CODE = byteArrayOf(0x00, 0x00, 0x00, 0x01)
    }
}

private fun MediaFormat.intOrNull(key: String): Int? =
    if (!containsKey(key)) {
        null
    } else {
        try {
            getInteger(key)
        } catch (_: Exception) {
            null
        }
    }

/** Android 5.x already validates cached wrappers on dequeue; indexed getters create tracked wrappers. */
internal fun shouldReuseCachedCodecBuffers(sdkInt: Int): Boolean =
    sdkInt in Build.VERSION_CODES.LOLLIPOP..Build.VERSION_CODES.LOLLIPOP_MR1

internal inline fun <T> codecBufferAt(
    cachedBuffers: Array<T>?,
    index: Int,
    currentBuffer: (Int) -> T?,
): T? = if (cachedBuffers != null && index in cachedBuffers.indices) {
    cachedBuffers[index]
} else {
    currentBuffer(index)
}

@Suppress("DEPRECATION")
private fun MediaCodec.cachedInputBuffersForAndroid5(): Array<ByteBuffer>? =
    if (shouldReuseCachedCodecBuffers(Build.VERSION.SDK_INT)) {
        runCatching { inputBuffers }.getOrNull()
    } else {
        null
    }

@Suppress("DEPRECATION")
private fun MediaCodec.cachedOutputBuffersForAndroid5(): Array<ByteBuffer>? =
    if (shouldReuseCachedCodecBuffers(Build.VERSION.SDK_INT)) {
        runCatching { outputBuffers }.getOrNull()
    } else {
        null
    }

private const val MEDIA_FORMAT_KEY_STRIDE = "stride"
private const val MEDIA_FORMAT_KEY_SLICE_HEIGHT = "slice-height"
private const val MAIN_SCREEN_TYPE = 110
private const val NANOS_PER_MILLISECOND = 1_000_000L
private const val SURFACE_DETACH_WAIT_NS = 700_000_000L

/** Decodes AAC-LC/Opus to PCM and plays it, or plays wired LPCM directly. */
private class AudioRenderer(
    val format: AudioFormat,
    private val advancedAudioChannelMapping: Boolean,
    private val mediaAudioStreamType: Int,
    private val phoneAudioStreamType: Int,
    private val assistantAudioStreamType: Int,
    private val navigationAudioStreamType: Int,
    private val audioFocus: AudioFocusCoordinator,
    private val mainMediaAudioBufferDurationMs: Int,
    @Volatile var mediaMetricsMonitor: MediaMetricsMonitor?,
    private val report: (String) -> Unit,
    private val routeDiagnostic: (AudioRouteDiagnosticEvent) -> Unit,
) : Closeable {
    private data class AudioPacket(val payload: ByteArray, val sample: Int)

    private val queue = ArrayBlockingQueue<AudioPacket>(MAX_QUEUED_PACKETS)
    @Volatile private var running = true
    @Volatile private var started = false
    private var codec: MediaCodec? = null
    private var cachedInputBuffers: Array<ByteBuffer>? = null
    private var cachedOutputBuffers: Array<ByteBuffer>? = null
    private var track: AudioTrack? = null
    private var pcm = ByteArray(64 * 1024)
    private var playbackStarted = false
    private var prebufferBytes = 0
    private var startThresholdBytes = 0
    private var fadeApplied = false
    private var droppedPacketsLogged = false
    private var firstOpusShortPacketLogged = false
    private var inputQueued = 0
    private var inputDropped = 0
    private val stats = AudioPlaybackStats()
    private val frameBytes = if (format.channels >= 2) 4 else 2
    private val bufferedMainMedia = MainMediaAudioBuffer.isMainMedia(format.audioType, format.payloadType)
    private val bufferProgress = AudioBufferProgress(frameBytes)
    private var underrunsAtPlaybackStart = 0
    private var totalBytesWritten = 0L
    private val playbackHead = PlaybackHeadPosition()
    private val timestampHead = PlaybackHeadPosition()
    private val audioTimestamp = AudioTimestamp()
    private var lastTimestampQueryNs = 0L
    private var latestOutputLatencyMs: Float? = null
    private var lastUnderruns = 0
    private var focusStreamType: Int? = null
    private var usageFallback = false
    private var lastRoutedDeviceType: Int? = null
    private var routedDeviceObserved = false
    private val outputBufferInfo = MediaCodec.BufferInfo()
    private val thread = Thread(::run, "carplay-audio").apply { isDaemon = true }

    fun start() {
        if (started) return
        started = true
        thread.start()
    }

    fun submit(payload: ByteArray, sample: Int) {
        val accepted = started && queue.offer(AudioPacket(payload, sample))
        stats.received(accepted)
        if (!accepted) {
            if (started && !droppedPacketsLogged) {
                droppedPacketsLogged = true
                Log.w(TAG, "audio queue full; dropping newest packets to bound latency")
            }
        }
    }

    override fun close() {
        running = false
        thread.interrupt()
    }

    private fun run() {
        var failure: String? = null
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            when (format.codec) {
                AudioCodecKind.AAC_LC -> configureCodec(MediaFormat.MIMETYPE_AUDIO_AAC)
                AudioCodecKind.OPUS -> configureCodec(MediaFormat.MIMETYPE_AUDIO_OPUS)
                AudioCodecKind.LPCM -> Unit
            }
            val focusStreamType = createTrack()
            track?.let { output ->
                focusStreamType?.let { streamType ->
                    audioFocus.acquire(output, mappedSelection().channel, streamType)
                }
            }
            while (running) {
                queue.poll(AUDIO_POLL_MILLIS, TimeUnit.MILLISECONDS)?.let(::handle)
                // Codec output can become ready after the final RTP packet in a burst.
                codec?.let(::drainCodec)
                maintainPlaybackBuffer()
                reportStats()
            }
        } catch (_: InterruptedException) {
            // Worker shut down.
        } catch (error: Exception) {
            if (running) {
                failure = error.javaClass.simpleName
                Log.e(TAG, "audio renderer worker failed", error)
            }
        } finally {
            reportStats(force = true)
            emitRouteDiagnostic(
                if (failure == null) {
                    AudioRouteDiagnosticState.STOPPED
                } else {
                    AudioRouteDiagnosticState.FAILED
                },
                failure,
            )
            release()
        }
    }

    private fun configureCodec(mime: String) {
        val mediaFormat = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mime)
            setInteger(MediaFormat.KEY_SAMPLE_RATE, format.sampleRate)
            setInteger(MediaFormat.KEY_CHANNEL_COUNT, format.channels)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                setInteger(MediaFormat.KEY_IS_ADTS, 1)
                setByteBuffer("csd-0", ByteBuffer.wrap(aacAudioSpecificConfig()))
            } else {
                setByteBuffer("csd-0", ByteBuffer.wrap(opusHead()))
                setByteBuffer("csd-1", ByteBuffer.wrap(opusCodecDelay()))
                setByteBuffer("csd-2", ByteBuffer.wrap(opusSeekPreRoll()))
            }
        }
        codec = try {
            MediaCodec.createDecoderByType(mime).also {
                it.configure(mediaFormat, null, null, 0)
                it.start()
                cachedInputBuffers = it.cachedInputBuffersForAndroid5()
                cachedOutputBuffers = it.cachedOutputBuffersForAndroid5()
                Log.i(TAG, "audio decoder configured mime=$mime name=${it.name}")
            }
        } catch (error: Exception) {
            Log.e(TAG, "audio decoder configuration failed mime=$mime", error)
            null
        }
    }

    private fun createTrack(): Int? {
        val encoding = AndroidAudioFormat.ENCODING_PCM_16BIT
        val channelMask = if (format.channels >= 2) AndroidAudioFormat.CHANNEL_OUT_STEREO
        else AndroidAudioFormat.CHANNEL_OUT_MONO
        val minBuffer = AudioTrack.getMinBufferSize(format.sampleRate, channelMask, encoding)
        if (minBuffer <= 0) {
            Log.e(TAG, "AudioTrack buffer size unavailable rate=${format.sampleRate} channels=${format.channels}")
            return null
        }
        val plan = MainMediaAudioBuffer.plan(bufferedMainMedia, mainMediaAudioBufferDurationMs,
            format.sampleRate, frameBytes / 2, minBuffer)
        val bufferBytes = plan.trackBufferBytes
        startThresholdBytes = plan.startBytes
        val channel = mappedSelection().channel
        val explicitStream = configuredStreamType(channel)
        // Explicit stream selection uses the public legacy constructor on API 21+.
        fun usageTrack() = AudioTrack(
            audioAttributes(),
            AndroidAudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(format.sampleRate)
                .setChannelMask(channelMask)
                .build(),
            bufferBytes,
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE,
        )
        var focusStreamType = explicitStream
        val built = try {
            @Suppress("DEPRECATION")
            AudioTrack(
                explicitStream,
                format.sampleRate,
                channelMask,
                encoding,
                bufferBytes,
                AudioTrack.MODE_STREAM,
            ).also {
                if (it.state != AudioTrack.STATE_INITIALIZED) {
                    it.release()
                    error("Legacy stream $explicitStream unavailable")
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "stream=$explicitStream unavailable; falling back to usage routing", error)
            focusStreamType = usageFallbackStreamType(channel)
            usageTrack()
        }
        if (built.state != AudioTrack.STATE_INITIALIZED) {
            built.release()
            error("Audio output did not initialize")
        }
        track = built
        this.focusStreamType = focusStreamType
        usageFallback = focusStreamType != explicitStream
        emitRouteDiagnostic(AudioRouteDiagnosticState.READY)
        if (bufferedMainMedia && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val capacity = runCatching { built.bufferSizeInFrames * frameBytes }.getOrDefault(0)
            startThresholdBytes = MainMediaAudioBuffer.startBytesFor(
                plan.startBytes, capacity, PREBUFFER_WRITE_CHUNK_BYTES, frameBytes,
            )
        }
        runCatching {
            report("Audio: ready type=${format.payloadType} audioType=${format.audioType} " +
                "mainMedia=$bufferedMainMedia capacityBytes=$bufferBytes startBytes=$startThresholdBytes")
        }
        return focusStreamType
    }

    private fun aacAudioSpecificConfig(): ByteArray {
        val frequencyIndex = MediaCodecSupport.aacFrequencyIndex(format.sampleRate)
        val value = (AAC_OBJECT_TYPE_LC shl 11) or
            (frequencyIndex shl 7) or
            (format.channels.coerceIn(1, 7) shl 3)
        return byteArrayOf((value ushr 8).toByte(), value.toByte())
    }

    private fun mappedSelection(): AudioChannelSelection {
        val mode = if (advancedAudioChannelMapping) {
            AudioChannelMappingMode.AUTOMOTIVE_BUS
        } else {
            AudioChannelMappingMode.MOBILE_COMPATIBLE
        }
        return AudioChannelMapper.map(
            audioType = format.audioType,
            payloadType = format.payloadType,
            mode = mode,
        )
    }

    private fun audioAttributes(): AudioAttributes {
        val selection = mappedSelection()
        val usage = usageFor(selection.channel)
        val contentType = contentTypeFor(selection.contentType)
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(contentType)
            .build()
            .also {
                Log.i(
                    TAG,
                    "audio route type=${format.payloadType} audioType=${format.audioType} " +
                        "channel=${selection.channel} " +
                        "usage=$usage contentType=$contentType",
                )
            }
    }

    private fun usageFor(channel: AudioChannel): Int = when (channel) {
        AudioChannel.MEDIA -> AudioAttributes.USAGE_MEDIA
        AudioChannel.PHONE -> AudioAttributes.USAGE_VOICE_COMMUNICATION
        AudioChannel.ASSISTANT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioAttributes.USAGE_ASSISTANT
        } else {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        }
        AudioChannel.NAVIGATION -> AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
    }

    private fun configuredStreamType(channel: AudioChannel): Int {
        return audioOutputStreamType(
            channel,
            mediaAudioStreamType,
            phoneAudioStreamType,
            assistantAudioStreamType,
            navigationAudioStreamType,
        )
    }

    private fun usageFallbackStreamType(channel: AudioChannel): Int = when (channel) {
        AudioChannel.MEDIA, AudioChannel.NAVIGATION -> AudioManager.STREAM_MUSIC
        AudioChannel.PHONE, AudioChannel.ASSISTANT -> AudioManager.STREAM_VOICE_CALL
    }

    private fun contentTypeFor(contentType: AudioContentType): Int = when (contentType) {
        AudioContentType.MUSIC -> AudioAttributes.CONTENT_TYPE_MUSIC
        AudioContentType.SPEECH -> AudioAttributes.CONTENT_TYPE_SPEECH
    }

    /** Minimal OpusHead CSD for the mono 48 kHz stream CarPlay negotiates. */
    private fun opusHead(): ByteArray {
        val head = ByteArray(19)
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(head, 0)
        head[8] = 1
        head[9] = format.channels.toByte()
        head[10] = 0x38
        head[11] = 0x01
        head[12] = format.sampleRate.toByte()
        head[13] = (format.sampleRate ushr 8).toByte()
        head[14] = (format.sampleRate ushr 16).toByte()
        head[15] = (format.sampleRate ushr 24).toByte()
        return head
    }

    private fun opusCodecDelay(): ByteArray =
        java.nio.ByteBuffer.allocate(8)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putLong(OPUS_CODEC_DELAY_NANOS)
            .array()

    private fun opusSeekPreRoll(): ByteArray =
        java.nio.ByteBuffer.allocate(8)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putLong(OPUS_SEEK_PRE_ROLL_NANOS)
            .array()

    private fun handle(packet: AudioPacket) {
        val payload = packet.payload
        val timestampUs = sampleTimestampUs(packet.sample)
        when (format.codec) {
            AudioCodecKind.LPCM -> writePcm(byteSwapS16(payload))
            AudioCodecKind.AAC_LC -> {
                if (payload.isNotEmpty()) feedCodec(payload, timestampUs, prependAdts = true)
            }
            AudioCodecKind.OPUS -> {
                if (payload.size < MIN_OPUS_PACKET_BYTES) {
                    if (!firstOpusShortPacketLogged) {
                        firstOpusShortPacketLogged = true
                        Log.w(TAG, "audio Opus skipping short packet bytes=${payload.size}")
                    }
                    return
                }
                feedCodec(payload, timestampUs)
            }
        }
    }

    private fun sampleTimestampUs(sample: Int): Long =
        (sample.toLong() and 0xffff_ffffL) * 1_000_000L / format.sampleRate

    private fun feedCodec(
        payload: ByteArray,
        presentationTimeUs: Long,
        prependAdts: Boolean = false,
    ) {
        val codec = codec ?: return
        val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
        if (index < 0) {
            inputDropped++
            if (inputDropped == 1) {
                Log.w(
                    TAG,
                    "audio decoder input unavailable codec=${format.codec} " +
                        "queued=$inputQueued dropped=$inputDropped",
                )
            }
            return
        }
        val input = codecBufferAt(cachedInputBuffers, index, codec::getInputBuffer) ?: return
        input.clear()
        val headerBytes = if (prependAdts) MediaCodecSupport.ADTS_HEADER_BYTES else 0
        val inputBytes = headerBytes + payload.size
        if (inputBytes <= input.remaining()) {
            if (prependAdts) {
                MediaCodecSupport.writeAdtsHeader(
                    input,
                    payload.size,
                    format.sampleRate,
                    format.channels,
                )
            }
            input.put(payload)
            codec.queueInputBuffer(index, 0, inputBytes, presentationTimeUs, 0)
            inputQueued++
        } else {
            codec.queueInputBuffer(index, 0, 0, 0, 0)
            inputDropped++
        }
        drainCodec(codec)
    }

    @Suppress("DEPRECATION")
    private fun drainCodec(codec: MediaCodec) {
        val info = outputBufferInfo
        while (running) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED ->
                    cachedOutputBuffers = codec.cachedOutputBuffersForAndroid5()
                index >= 0 -> {
                    val size = info.size
                    if (size > 0) {
                        val output =
                            codecBufferAt(cachedOutputBuffers, index, codec::getOutputBuffer)
                        if (output != null) {
                            if (size > pcm.size) pcm = ByteArray(size)
                            output.position(info.offset)
                            output.limit(info.offset + size)
                            output.get(pcm, 0, size)
                            writePcm(pcm, 0, size)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
        }
    }

    private fun writePcm(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        val track = track ?: return
        if (!fadeApplied) {
            applyFadeIn(data, offset, length)
            fadeApplied = true
        }
        var written = 0
        while (written < length && running) {
            val writeLength = if (playbackStarted) {
                length - written
            } else {
                minOf(length - written, PREBUFFER_WRITE_CHUNK_BYTES)
            }
            val writeStarted = System.nanoTime()
            val count = if (bufferedMainMedia && !playbackStarted) {
                // API 21 has this nonblocking ByteBuffer overload. If a ROM silently grants a
                // smaller buffer, a full paused track returns zero instead of deadlocking here.
                track.write(ByteBuffer.wrap(data, offset + written, writeLength),
                    writeLength, AudioTrack.WRITE_NON_BLOCKING)
            } else track.write(data, offset + written, writeLength)
            val now = System.nanoTime()
            stats.written(writeLength, count, now - writeStarted)
            if (count == 0 && !playbackStarted && prebufferBytes > 0) {
                startPlayback(track)
                continue
            }
            if (count <= 0) break
            written += count
            totalBytesWritten += count
            bufferProgress.written(count)
            // Timestamp support exists since API 19; some vendor implementations still throw.
            mediaMetricsMonitor?.let { monitor ->
                runCatching {
                    val totalFrames = totalBytesWritten / frameBytes
                    val head = playbackHead.update(track.playbackHeadPosition.toLong())
                    monitor.recordAudioBuffer(
                        totalFrames, head, format.sampleRate, now,
                        outputLatencyMs(track, totalFrames, now),
                    )
                }
            }
            if (!playbackStarted) {
                prebufferBytes += count
                if (prebufferBytes >= startThresholdBytes) {
                    startPlayback(track)
                }
            }
        }
    }

    private fun startPlayback(track: AudioTrack) {
        track.play()
        playbackStarted = true
        underrunsAtPlaybackStart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            runCatching { track.underrunCount }.getOrDefault(0) else 0
        Log.i(TAG, "audio playback started type=${format.payloadType} bufferedBytes=$prebufferBytes")
        emitRouteDiagnostic(AudioRouteDiagnosticState.PLAYING)
    }

    private fun maintainPlaybackBuffer() {
        val output = track ?: return
        if (!bufferedMainMedia || !playbackStarted || !queue.isEmpty()) return
        runCatching {
            val underrun = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                output.underrunCount > underrunsAtPlaybackStart else true
            if (bufferProgress.shouldRebuffer(true, playbackStarted, underrun,
                    queue.isEmpty(), output.playbackHeadPosition)) {
                // Pause only after all PCM drained. Do not flush or reset the playback clock.
                output.pause()
                playbackStarted = false
                prebufferBytes = 0
            }
        }
    }

    private fun outputLatencyMs(track: AudioTrack, totalFrames: Long, now: Long): Float? {
        if (!playbackStarted) return null
        if (now - lastTimestampQueryNs < 200_000_000L) return latestOutputLatencyMs
        lastTimestampQueryNs = now
        latestOutputLatencyMs = try {
            if (track.getTimestamp(audioTimestamp)) {
                val position = timestampHead.update(audioTimestamp.framePosition)
                val elapsed = (now - audioTimestamp.nanoTime).coerceAtLeast(0)
                val presented = position + (elapsed.toDouble() * format.sampleRate / 1e9).toLong()
                MediaMetricsMonitor.audioLatencyMs(totalFrames, presented, format.sampleRate)
            } else null
        } catch (_: Exception) { null }
        return latestOutputLatencyMs
    }

    private fun reportStats(force: Boolean = false) {
        val summary = stats.summary(force) ?: return
        // Diagnostics must never abort media playback on a vendor API/reporting failure.
        runCatching {
            val current = track
            val underruns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
                current?.underrunCount ?: 0 else 0
            val head = current?.let { playbackHead.update(it.playbackHeadPosition.toLong()) }
            val queued = head?.let { (totalBytesWritten / frameBytes - it).coerceAtLeast(0) }
            val route = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) current?.routedDevice?.type else null
            val capacity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) current?.bufferSizeInFrames else null
            if (route != null && (!routedDeviceObserved || route != lastRoutedDeviceType)) {
                routedDeviceObserved = true
                lastRoutedDeviceType = route
                emitRouteDiagnostic(AudioRouteDiagnosticState.PLAYING)
            }
            report("Audio: type=${format.payloadType} audioType=${format.audioType} codec=${format.codec} " +
                "queue=${queue.size} underruns=+${underruns - lastUnderruns} " +
                "routeType=${route ?: -1} trackState=${current?.state ?: -1} " +
                "playState=${current?.playState ?: -1} trackBufferFrames=${capacity ?: -1} " +
                "playbackHeadFrames=${head ?: -1} estimatedQueuedFrames=${queued ?: -1} " +
                "decoderDropped=$inputDropped $summary")
            lastUnderruns = underruns
        }
    }

    private fun emitRouteDiagnostic(
        state: AudioRouteDiagnosticState,
        failure: String? = null,
    ) {
        val selection = mappedSelection()
        val output = track
        val routedDeviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching { output?.routedDevice?.type }.getOrNull()
        } else {
            null
        }
        runCatching {
            routeDiagnostic(
                AudioRouteDiagnosticEvent(
                    state = state,
                    payloadType = format.payloadType,
                    audioType = format.audioType,
                    codec = format.codec,
                    sampleRate = format.sampleRate,
                    channels = format.channels,
                    channel = selection.channel.name,
                    usage = usageFor(selection.channel),
                    contentType = contentTypeFor(selection.contentType),
                    configuredStreamType = configuredStreamType(selection.channel),
                    focusStreamType = focusStreamType
                        ?: usageFallbackStreamType(selection.channel),
                    usageFallback = usageFallback,
                    audioTrackState = output?.state,
                    playState = output?.playState,
                    routedDeviceType = routedDeviceType,
                    failure = failure,
                ),
            )
        }
    }

    private fun applyFadeIn(data: ByteArray, offset: Int, length: Int) {
        val samples = (length - length % 2) / 2
        val fadeSamples = minOf(samples, maxOf(1, format.sampleRate / 100))
        for (index in 0 until fadeSamples) {
            val position = offset + index * 2
            val sample = (data[position].toInt() and 0xff) or (data[position + 1].toInt() shl 8)
            val scaled = (sample.toLong() * (index + 1) / fadeSamples).toInt()
            data[position] = scaled.toByte()
            data[position + 1] = (scaled shr 8).toByte()
        }
    }

    private fun byteSwapS16(source: ByteArray): ByteArray {
        for (index in 0 until source.size - 1 step 2) {
            val tmp = source[index]
            source[index] = source[index + 1]
            source[index + 1] = tmp
        }
        return source
    }

    @Synchronized
    private fun release() {
        val codec = codec
        this.codec = null
        cachedInputBuffers = null
        cachedOutputBuffers = null
        if (codec != null) {
            try {
                codec.stop()
            } catch (_: Exception) {
                // Best effort.
            }
            try {
                codec.release()
            } catch (_: Exception) {
                // Best effort.
            }
        }
        val track = track
        this.track = null
        if (track != null) {
            audioFocus.release(track)
            try {
                track.pause()
            } catch (_: Exception) {
                // Best effort.
            }
            try {
                track.flush()
            } catch (_: Exception) {
                // Best effort.
            }
            try {
                track.release()
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val AAC_OBJECT_TYPE_LC = 2
        const val MIN_OPUS_PACKET_BYTES = 4
        const val OPUS_CODEC_DELAY_NANOS = 6_500_000L
        const val OPUS_SEEK_PRE_ROLL_NANOS = 80_000_000L
        const val INPUT_TIMEOUT_US = 10_000L
        const val AUDIO_POLL_MILLIS = 10L
        const val MAX_QUEUED_PACKETS = 64
        const val PREBUFFER_WRITE_CHUNK_BYTES = 2 * 1024
    }
}
