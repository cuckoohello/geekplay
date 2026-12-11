package com.geekplay.media

import android.content.Context
import android.graphics.ImageFormat
import android.media.AudioAttributes
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioPayload
import com.geekplay.media.MediaSink
import com.geekplay.media.MicrophoneConfig
import com.geekplay.media.VideoCodec
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class VideoDecoderFailure(
    val streamType: Int,
    val codec: VideoCodec,
    val width: Int,
    val height: Int,
    val detail: String,
)

/**
 * Android rendering backend for projection media engines. Video frames are
 * decoded with MediaCodec onto a Surface; audio streams are decoded to PCM and
 * played through AudioTrack. Call [close] when the session tears down.
 */
class AndroidMediaSink(
    private val context: Context,
    surface: Surface? = null,
    videoWidth: Int = 1280,
    videoHeight: Int = 720,
    private val videoFrameRate: Int = 30,
    private val preferSoftwareHevcDecoder: Boolean = false,
    private val advancedAudioChannelMapping: Boolean = false,
    private val mainMediaAudioBufferDurationMs: Int = MainMediaAudioBuffer.DEFAULT_DURATION_MS,
    private var navigationAudioOutputPlan: NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = null,
        ),
    private val diagnosticLoggingEnabled: Boolean = false,
    private val streamRoles: MediaStreamRoleResolver,
    private val microphoneUplinkFactory: MicrophoneUplinkFactory? = null,
    mediaMetricsMonitor: MediaMetricsMonitor? = null,
    private var audioOutputs: com.geekplay.vehicle.audio.AudioOutputSettings = com.geekplay.vehicle.audio.AudioOutputSettings(),
    private val videoSmoothnessProbe: VideoSmoothnessProbe? = null,
) : MediaSink {
    private fun resolvedNavigationPlan(plan: NavigationAudioOutputPlan) = plan.withRoute(audioOutputs.navigation)

    private val defaultSurface = surface
    private val screenStreamActiveChanged =
        AtomicReference<((Int, Boolean) -> Unit)?>(null)
    private val surfaces = ConcurrentHashMap<Int, Surface>()
    private val videoDecoders = ConcurrentHashMap<Int, VideoDecoder>()
    private var videoWidth = videoWidth
    private var videoHeight = videoHeight
    private val displayRefreshPeriodNs: Long = runCatching {
        val rate = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.defaultDisplay?.refreshRate ?: 60f
        if (rate > 1f) (1_000_000_000.0 / rate).toLong() else 16_666_667L
    }.getOrDefault(16_666_667L)
    private val audioRenderers = ConcurrentHashMap<Int, AudioRenderer>()
    private val observedAudio = mutableSetOf<Int>()
    private val createdAtNs = System.nanoTime()
    private val retainedAudioClosures = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val audioRetentionExecutor =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "projection-audio-retention").apply { isDaemon = true }
        }
    private val microphoneUplinks = ConcurrentHashMap<Int, Closeable>()
    private val mediaDucking = MediaDucking { message -> Log.i(TAG, message) }
    private val videoRecoveryHandlers = ConcurrentHashMap<Int, () -> Boolean>()
    private val pendingVideoCodec = ConcurrentHashMap<Int, VideoCodec>()
    private val videoDecoderFailureListener =
        AtomicReference<((VideoDecoderFailure) -> Unit)?>(null)
    private val firstVideoFrameListener = AtomicReference<((VideoCodec) -> Unit)?>(null)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val speechFocus = SpeechAudioFocus(
        outputs = audioOutputs,
        request = ::requestSpeechFocus,
        abandon = ::abandonSpeechFocus,
    )
    private val speechFocusListener = AudioManager.OnAudioFocusChangeListener {}
    private val navigationFocusListener = AudioManager.OnAudioFocusChangeListener {}
    private var navigationAudioActive = false
    private var navigationFocusHeld = false
    @Volatile private var closed = false
    @Volatile private var mediaMetricsMonitor = mediaMetricsMonitor

    @Synchronized
    fun diagnostics(): ProjectionMediaEvidence {
        val primary = videoDecoders.entries.firstOrNull {
            streamRoles.videoRole(it.key) == VideoStreamRole.PRIMARY
        }?.value
        val firstFrame = primary?.firstRenderedAtNs?.takeIf { it >= createdAtNs }
        val media = audioRenderers.entries.firstOrNull {
            it.key in observedAudio && it.value.role == AudioStreamRole.MAIN_MEDIA
        }?.value
        val navigation = audioRenderers.entries.firstOrNull {
            it.key in observedAudio && it.value.role == AudioStreamRole.NAVIGATION
        }?.value
        return ProjectionMediaEvidence(
            firstFrameMillis = firstFrame?.let { (it - createdAtNs) / 1_000_000L },
            decoderName = primary?.configuredDecoderName,
            videoCodec = primary?.configuredCodec,
            recentFrames = primary?.recentFrames?.countInLastSecond(System.nanoTime()),
            mediaObserved = media != null,
            navigationObserved = navigation != null,
            microphoneStarted = microphoneUplinks.isNotEmpty(),
            mediaChannel = media?.diagnosticChannel,
            navigationChannel = navigation?.diagnosticChannel,
            navigationFocusHeld = navigationFocusHeld.takeIf { navigation != null },
            mediaUnderruns = media?.diagnosticUnderruns(),
            firstFrameRenderedAtNanos = firstFrame,
        )
    }

    fun setSurface(type: Int, surface: Surface) {
        surfaces[type] = surface
        videoDecoders[type]?.setSurface(surface)
    }

    fun clearSurface(type: Int, surface: Surface) {
        if (!surfaces.remove(type, surface)) return
        val decoder = videoDecoders[type] ?: return
        val detached = decoder.detachSurface(
            surface = surface,
            park =
                streamRoles.videoRole(type) == VideoStreamRole.PRIMARY &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.M,
            timeoutMillis = SURFACE_DETACH_TIMEOUT_MS,
        )
        if (!detached && videoDecoders.remove(type, decoder)) {
            Log.w(TAG, "video surface detach timed out type=$type; closing decoder")
            decoder.closeAndAwait(SURFACE_DETACH_GRACE_MS)
        }
    }

    fun attachScreenStreamListener(listener: (Int, Boolean) -> Unit): Closeable {
        screenStreamActiveChanged.set(listener)
        return Closeable {
            screenStreamActiveChanged.compareAndSet(listener, null)
        }
    }

    fun attachVideoDecoderFailureListener(
        listener: (VideoDecoderFailure) -> Unit,
    ): Closeable {
        videoDecoderFailureListener.set(listener)
        return Closeable {
            videoDecoderFailureListener.compareAndSet(listener, null)
        }
    }

    fun attachFirstVideoFrameListener(listener: (VideoCodec) -> Unit): Closeable {
        firstVideoFrameListener.set(listener)
        return Closeable { firstVideoFrameListener.compareAndSet(listener, null) }
    }

    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        mediaMetricsMonitor = monitor
        videoDecoders.values.forEach { it.setMediaMetricsMonitor(monitor) }
        audioRenderers.values.forEach { it.setMediaMetricsMonitor(monitor) }
    }

    override fun onVideoRecoveryHandler(type: Int, requestKeyFrame: (() -> Boolean)?) {
        if (requestKeyFrame == null) videoRecoveryHandlers.remove(type)
        else videoRecoveryHandlers[type] = requestKeyFrame
    }

    override fun onVideoCodec(type: Int, codec: VideoCodec) {
        pendingVideoCodec[type] = codec
    }

    override fun onVideoConfig(type: Int, codecData: ByteArray) {
        val codec = pendingVideoCodec[type] ?: VideoCodec.H264
        if (videoSmoothnessProbe?.active == true && streamRoles.videoRole(type) == VideoStreamRole.PRIMARY) {
            videoSmoothnessProbe.codec = codec
        }
        videoDecoder(type).configure(codec, codecData)
    }

    override fun onVideoFrame(type: Int, payload: VideoPayload) {
        try {
            val renderer = synchronized(videoDecoders) { if (closed) null else videoDecoder(type) }
            if (renderer == null) payload.close() else renderer.submit(payload, System.nanoTime() / 1_000L)
        } catch (error: Throwable) {
            payload.close()
            throw error
        }
    }

    override fun onScreenStreamActive(type: Int, active: Boolean) {
        if (!active) {
            videoDecoders.remove(type)?.close()
            pendingVideoCodec.remove(type)
            videoRecoveryHandlers.remove(type)
        }
        screenStreamActiveChanged.get()?.invoke(type, active)
    }

    /** Call after the previous AirPlay session has closed and before accepting its successor. */
    fun updateVideoSize(width: Int, height: Int) = synchronized(videoDecoders) {
        require(width > 0 && height > 0)
        videoDecoders.values.forEach(VideoDecoder::close)
        videoDecoders.clear()
        pendingVideoCodec.clear()
        videoWidth = width
        videoHeight = height
    }

    @Synchronized
    override fun onAudioStarted(type: Int, format: AudioFormat, firstSample: Int) {
        if (closed) return
        observedAudio.add(type)
        retainedAudioClosures.remove(type)?.cancel(false)
        audioRenderer(type, format)?.apply {
            start()
        }
        val role = streamRoles.audioRole(type, format)
        if (role == AudioStreamRole.MAIN_MEDIA) mediaDucking.reset()
        speechFocus.start(type, role)
        if (role == AudioStreamRole.NAVIGATION) {
            setNavigationAudioActive(true)
        }
    }

    override fun onAudioPayload(type: Int, format: AudioFormat, payload: AudioPayload, sample: Int) {
        val renderer = audioRenderer(type, format)
        if (renderer == null) payload.close() else renderer.submit(payload, sample)
    }

    @Synchronized
    override fun onAudioStopped(type: Int) {
        if (closed) return
        observedAudio.remove(type)
        speechFocus.stop(type)
        if (
            audioRenderers[type]?.role == AudioStreamRole.MAIN_MEDIA ||
            streamRoles.audioRole(type, null) == AudioStreamRole.MAIN_MEDIA
        ) {
            mediaDucking.reset()
        }
        if (
            audioRenderers[type]?.role == AudioStreamRole.NAVIGATION ||
            streamRoles.audioRole(type, null) == AudioStreamRole.NAVIGATION
        ) {
            setNavigationAudioActive(false)
        }
        val renderer = audioRenderers[type] ?: return
        retainedAudioClosures.remove(type)?.cancel(false)
        if (!renderer.canRetainForReconnect()) {
            if (audioRenderers.remove(type, renderer)) renderer.close()
            return
        }
        renderer.retainForReconnect()
        Log.i(TAG, "retaining main audio renderer type=$type")
        val futureRef = AtomicReference<ScheduledFuture<*>>()
        val future = audioRetentionExecutor.schedule(
            {
                synchronized(this@AndroidMediaSink) {
                    val scheduled = futureRef.get()
                    if (
                        scheduled != null &&
                        retainedAudioClosures.remove(type, scheduled) &&
                        audioRenderers.remove(type, renderer)
                    ) {
                        Log.i(TAG, "retained main audio renderer expired type=$type")
                        renderer.close()
                    }
                }
            },
            MAIN_AUDIO_RETENTION_MS,
            TimeUnit.MILLISECONDS,
        )
        futureRef.set(future)
        retainedAudioClosures[type] = future
    }

    override fun onMicrophoneStarted(type: Int, config: MicrophoneConfig) {
        val factory = microphoneUplinkFactory ?: return
        synchronized(microphoneUplinks) {
            if (microphoneUplinks.containsKey(type)) return
            factory.start(config)?.let { microphoneUplinks[type] = it }
        }
    }

    override fun onMicrophoneStopped(type: Int) {
        microphoneUplinks.remove(type)?.close()
    }

    override fun onAudioDuck(ducked: Boolean, params: Map<String, Any?>) {
        if (resolvedNavigationPlan(navigationAudioOutputPlan).ducking !=
            com.geekplay.vehicle.audio.NavigationAudioPolicy.SOFTWARE
        ) {
            return
        }
        val now = System.nanoTime()
        if (ducked) {
            val request = AudioDuckRequest.duck(params)
            mediaDucking.duck(request, now)
            Log.i(TAG, "audio media ducked level=${request.level} rampMs=${request.rampMillis}")
        } else {
            val request = AudioDuckRequest.unduck(params)
            mediaDucking.unduck(request, now)
            Log.i(TAG, "audio media unducked rampMs=${request.rampMillis}")
        }
    }

    @Synchronized
    fun close() {
        if (closed) return
        setNavigationAudioActive(false)
        mediaDucking.reset()
        speechFocus.close()
        screenStreamActiveChanged.set(null)
        synchronized(videoDecoders) {
            closed = true
            videoDecoders.values.forEach(VideoDecoder::close)
            videoDecoders.clear()
        }
        videoRecoveryHandlers.clear()
        pendingVideoCodec.clear()
        videoDecoderFailureListener.set(null)
        firstVideoFrameListener.set(null)
        retainedAudioClosures.values.forEach { it.cancel(false) }
        retainedAudioClosures.clear()
        audioRetentionExecutor.shutdownNow()
        audioRenderers.values.forEach(AudioRenderer::close)
        audioRenderers.clear()
        microphoneUplinks.values.forEach(Closeable::close)
        microphoneUplinks.clear()
    }

    private fun videoDecoder(type: Int): VideoDecoder = synchronized(videoDecoders) {
        check(!closed) { "Media sink is closed" }
        val primary = streamRoles.videoRole(type) == VideoStreamRole.PRIMARY
        videoDecoders[type] ?: VideoDecoder(
            type,
            surfaces[type] ?: defaultSurface,
            videoWidth,
            videoHeight,
            videoFrameRate,
            preferSoftwareHevcDecoder,
            mediaMetricsMonitor,
            requestKeyFrame = { videoRecoveryHandlers[type]?.invoke() ?: false },
            onRepeatedStartupFailure = { failure ->
                if (primary && videoSmoothnessProbe?.active == true) videoSmoothnessProbe.decoderFailure = failure
                videoDecoderFailureListener.get()?.invoke(failure)
            },
            onFirstFrame = { codec -> if (primary) firstVideoFrameListener.get()?.invoke(codec) },
            dedicatedOutputThread = primary,
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            refreshPeriodNs = displayRefreshPeriodNs.takeIf { primary },
            smoothnessProbe = videoSmoothnessProbe.takeIf { primary },
        ).also {
            videoDecoders[type] = it
        }
    }

    @Synchronized
    private fun audioRenderer(type: Int, format: AudioFormat): AudioRenderer? {
        if (closed) return null
        val existing = audioRenderers[type]
        if (existing?.format == format) return existing
        existing?.close()
        val role = streamRoles.audioRole(type, format)
        return AudioRenderer(
            format,
            role,
            legacyStreamType = when (role) {
                AudioStreamRole.MAIN_MEDIA -> audioOutputs.media
                AudioStreamRole.ASSISTANT -> audioOutputs.assistant.channel
                AudioStreamRole.PHONE -> audioOutputs.phone.channel
                AudioStreamRole.NAVIGATION -> resolvedNavigationPlan(navigationAudioOutputPlan).let { plan -> plan.streamType.takeIf { plan.useLegacyStream } }
                else -> null
            },
            advancedAudioChannelMapping = advancedAudioChannelMapping,
            downmixToMono = audioOutputs.downmixToMono,
            mainMediaAudioBufferDurationMs = mainMediaAudioBufferDurationMs,
            mediaMetricsMonitor = mediaMetricsMonitor,
            diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            mediaDucking = mediaDucking,
        ).also {
            audioRenderers[type] = it
        }
    }

    @Synchronized
    fun updateNavigationAudioOutputPlan(plan: NavigationAudioOutputPlan) {
        val resolved = resolvedNavigationPlan(plan)
        require(resolved.streamType == resolvedNavigationPlan(navigationAudioOutputPlan).streamType) { "Audio route changes need a new renderer" }
        if (plan == navigationAudioOutputPlan) return
        navigationAudioOutputPlan = plan
        updateNavigationFocus()
    }

    @Synchronized
    fun updateAudioOutputs(settings: com.geekplay.vehicle.audio.AudioOutputSettings) {
        require(audioOutputs.hasSameOutputFormat(settings)) { "Audio route changes need a new renderer" }
        audioOutputs = settings
        speechFocus.update(settings)
        updateNavigationFocus()
    }

    @Synchronized
    @Suppress("DEPRECATION")
    private fun setNavigationAudioActive(active: Boolean) {
        if (navigationAudioActive == active) return
        navigationAudioActive = active
        updateNavigationFocus()
    }

    @Suppress("DEPRECATION")
    private fun requestSpeechFocus(stream: Int): Boolean {
        val granted = audioManager?.requestAudioFocus(
            speechFocusListener, stream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
        ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        Log.i(TAG, "speech audio focus stream=$stream granted=$granted")
        return granted
    }

    @Suppress("DEPRECATION")
    private fun abandonSpeechFocus() {
        audioManager?.abandonAudioFocus(speechFocusListener)
    }

    @Suppress("DEPRECATION")
    private fun updateNavigationFocus() {
        val plan = resolvedNavigationPlan(navigationAudioOutputPlan)
        val focusGain =
            if (navigationAudioActive) plan.focusGain?.platformValue else null
        if (focusGain == null) {
            if (navigationFocusHeld) {
                audioManager?.abandonAudioFocus(navigationFocusListener)
                navigationFocusHeld = false
            }
        } else if (!navigationFocusHeld) {
            navigationFocusHeld =
                audioManager?.requestAudioFocus(
                    navigationFocusListener,
                    plan.streamType,
                    focusGain,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        Log.i(
            TAG,
            "navigation audio active=$navigationAudioActive stream=${plan.streamType} " +
                "focusGain=${focusGain ?: "NONE"} focusHeld=$navigationFocusHeld",
        )
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val MAIN_AUDIO_RETENTION_MS = 15_000L
        const val SURFACE_DETACH_TIMEOUT_MS = 1_500L
        const val SURFACE_DETACH_GRACE_MS = 500L
    }
}

private sealed interface VideoJob {
    data class Config(val codec: VideoCodec, val codecData: ByteArray) : VideoJob
    data class Frame(val payload: VideoPayload, val receivedUs: Long) : VideoJob
    data object Wake : VideoJob
}

private class SurfaceDetachRequest(
    val surface: Surface,
    val park: Boolean,
) {
    private val completed = CountDownLatch(1)

    fun complete() = completed.countDown()

    fun await(timeoutMillis: Long): Boolean =
        try {
            completed.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
}

private class VideoParkingOutput(width: Int, height: Int) : Closeable {
    private val lock = Any()
    private val thread = HandlerThread("projection-video-parking").apply { start() }
    private val reader = ImageReader.newInstance(
        width.coerceAtLeast(1),
        height.coerceAtLeast(1),
        ImageFormat.PRIVATE,
        3,
    )
    private var closed = false

    val surface: Surface = reader.surface

    init {
        reader.setOnImageAvailableListener(
            { source ->
                synchronized(lock) {
                    if (!closed) source.acquireLatestImage()?.close()
                }
            },
            Handler(thread.looper),
        )
    }

    override fun close() {
        try {
            synchronized(lock) {
                if (!closed) {
                    closed = true
                    reader.close()
                }
            }
        } finally {
            thread.quitSafely()
        }
    }
}

/** Serial MediaCodec video decoder: one worker owns configure and frame feeding. */
private class VideoDecoder(
    private val streamType: Int,
    surface: Surface?,
    private val width: Int,
    private val height: Int,
    private val frameRate: Int,
    private val preferSoftwareHevcDecoder: Boolean,
    mediaMetricsMonitor: MediaMetricsMonitor?,
    private val requestKeyFrame: () -> Boolean,
    private val onRepeatedStartupFailure: (VideoDecoderFailure) -> Unit,
    private val onFirstFrame: (VideoCodec) -> Unit,
    dedicatedOutputThread: Boolean,
    private val diagnosticLoggingEnabled: Boolean,
    refreshPeriodNs: Long? = null,
    private val smoothnessProbe: VideoSmoothnessProbe? = null,
) : Closeable {
    private val queue = VideoWorkQueue<VideoJob>(8) { job ->
        if (job is VideoJob.Frame) job.payload.close()
    }
    private val surfaceDetachRequests = ConcurrentLinkedQueue<SurfaceDetachRequest>()
    private val surfaceRequestLock = Any()
    private val outputLock = Object()
    @Volatile private var running = true
    @Volatile private var decoder: MediaCodec? = null
    @Volatile var configuredDecoderName: String? = null
        private set
    @Volatile var configuredCodec: VideoCodec? = null
        private set
    @Volatile var firstRenderedAtNs: Long = 0L
        private set
    val recentFrames = RecentVideoFrames()
    private val videoPacer = refreshPeriodNs?.let { VideoOutputPacer(it, release = ::releaseVideoOutput) }
    @Volatile private var outputFailure: Exception? = null
    private var dequeuingOutputFrom: MediaCodec? = null
    private var pump: CodecDecodePump? = null
    private var syncGate: VideoSyncGate? = null
    private var cachedInputBuffers: Array<ByteBuffer>? = null
    private var pendingSinceNs = 0L
    private var lastPtsUs = 0L
    private val maxFrameAgeUs = videoFrameAgeLimitNanos(Build.VERSION.SDK_INT) / 1_000L
    private var statsStartNs = System.nanoTime()
    private val inputCount = AtomicInteger()
    private val outputCount = AtomicInteger()
    private val inputRetries = AtomicInteger()
    private val syncSkips = AtomicInteger()
    private val maxOutputAgeUs = AtomicLong()
    private var needsKeyFrame = false
    private var lastKeyFrameRequestNs = 0L
    @Volatile private var requestedSurface: Surface? = surface
    private var outputSurface: Surface? = surface
    private var parkingOutput: VideoParkingOutput? = null
    private var parkingStartedNs = 0L
    private var heldFrame: VideoJob.Frame? = null
    private var pendingPayload: VideoPayload? = null
    private var lastConfig: VideoJob.Config? = null
    @Volatile private var renderedFrameLogged = false
    private var submittedFrameLogged = false
    private var duplicateConfigLogged = false
    private var awaitingConfigLogged = false
    @Volatile private var startupFailures = 0
    @Volatile private var startupFailureReported = false
    private val outputInfo = MediaCodec.BufferInfo()
    @Volatile private var mediaMetricsMonitor = mediaMetricsMonitor
    private val outputThread = if (dedicatedOutputThread) {
        Thread(::runOutput, "projection-video-output").apply { isDaemon = true }
    } else {
        null
    }
    private val thread = Thread(::run, "projection-video").apply { isDaemon = true }

    init {
        outputThread?.start()
        thread.start()
    }

    fun configure(codec: VideoCodec, codecData: ByteArray) {
        queue.control(VideoJob.Config(codec, codecData.copyOf()))
    }

    fun submit(payload: VideoPayload, arrivalUs: Long) {
        if (smoothnessProbe?.active == true) smoothnessProbe.input(arrivalUs * 1_000L)
        if (!queue.frame(VideoJob.Frame(payload, arrivalUs))) payload.close()
    }

    fun setSurface(surface: Surface?) {
        synchronized(surfaceRequestLock) {
            requestedSurface = surface
        }
        queue.control(VideoJob.Wake)
    }

    fun detachSurface(surface: Surface, park: Boolean, timeoutMillis: Long): Boolean {
        val request = SurfaceDetachRequest(surface, park)
        synchronized(surfaceRequestLock) {
            if (requestedSurface === surface) requestedSurface = null
            surfaceDetachRequests.offer(request)
        }
        queue.control(VideoJob.Wake)
        return request.await(timeoutMillis)
    }

    fun closeAndAwait(timeoutMillis: Long): Boolean {
        close()
        var interrupted = false
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        try {
            thread.join(timeoutMillis)
            outputThread?.let { output ->
                val remainingNs = deadlineNs - System.nanoTime()
                if (remainingNs > 0L) {
                    output.join(
                        TimeUnit.NANOSECONDS.toMillis(remainingNs).coerceAtLeast(1L),
                    )
                }
            }
        } catch (_: InterruptedException) {
            interrupted = true
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
        return !thread.isAlive && outputThread?.isAlive != true
    }

    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        mediaMetricsMonitor = monitor
    }

    override fun close() {
        running = false
        queue.close()
        thread.interrupt()
        synchronized(outputLock) {
            outputLock.notifyAll()
        }
        outputThread?.interrupt()
    }

    private fun isFrameStale(frame: VideoJob.Frame): Boolean {
        if (frame.receivedUs <= 0L) return false
        val ageUs = System.nanoTime() / 1_000L - frame.receivedUs
        return ageUs > maxFrameAgeUs
    }

    private fun recoverFromBacklog() {
        val dropped = queue.discardFrames()
        pump?.clear()
        syncGate?.reset()
        needsKeyFrame = true
        lastKeyFrameRequestNs = 0L
        val codec = decoder
        if (codec != null && runCatching { codec.flush() }.isFailure) {
            releaseDecoder()
        }
        Log.w(
            TAG,
            "video backlog exceeded ${maxFrameAgeUs / 1_000}ms; " +
                "dropped=$dropped; waiting for keyframe",
        )
    }

    private fun run() {
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            while (running) {
                try {
                    outputFailure?.let { failure ->
                        synchronized(outputLock) {
                            if (outputFailure === failure) {
                                outputFailure = null
                                outputLock.notifyAll()
                            }
                        }
                        throw failure
                    }
                    processSurfaceDetachRequests()
                    expireParkingIfDue()
                    if (outputSurface !== requestedSurface) changeSurface(requestedSurface)
                    if (needsKeyFrame && outputSurface != null &&
                        System.nanoTime() - lastKeyFrameRequestNs >= KEY_FRAME_REQUEST_INTERVAL_NS
                    ) {
                        lastKeyFrameRequestNs = System.nanoTime()
                        Log.i(TAG, "video recovery key frame requested sent=${requestKeyFrame()}")
                    }
                    // Poll output independently of input arrival, including the final/static frame.
                    pump?.tick()
                    if (diagnosticLoggingEnabled) logVideoStats()
                    if (pump?.hasPending == true) {
                        check(System.nanoTime() - pendingSinceNs < INPUT_STALL_NS) {
                            "Video decoder input stalled; waiting for a new random access frame"
                        }
                        Thread.sleep(2)
                        continue
                    }
                    if (heldFrame != null && outputSurface == null) {
                        Thread.sleep(5)
                        continue
                    }
                    when (val job = heldFrame ?: queue.poll(nextInputWaitMillis())) {
                        is VideoJob.Config -> configureDecoder(job)
                        is VideoJob.Frame -> {
                            if (outputSurface != null && isFrameStale(job)) {
                                heldFrame = null
                                job.payload.close()
                                recoverFromBacklog()
                            } else {
                                // Preserve the initial random access picture until a Surface exists.
                                heldFrame = if (outputSurface == null) job else null
                                if (outputSurface != null) feed(job)
                            }
                        }
                        VideoJob.Wake -> Unit
                        null -> Unit
                    }
                } catch (error: InterruptedException) {
                    throw error
                } catch (error: Exception) {
                    if (running) Log.e(TAG, "video decoder failed; restarting at random access", error)
                    reportStartupFailure(error)
                    releaseDecoder()
                    needsKeyFrame = true
                }
            }
        } catch (_: InterruptedException) {
            // Worker shut down.
        } finally {
            running = false
            queue.close()
            heldFrame?.payload?.close()
            heldFrame = null
            releaseDecoder()
            closeParkingOutput()
            synchronized(outputLock) {
                outputLock.notifyAll()
            }
            outputThread?.interrupt()
            outputThread?.let { output ->
                if (output !== Thread.currentThread()) {
                    try {
                        output.join(OUTPUT_THREAD_EXIT_WAIT_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            }
            while (true) {
                surfaceDetachRequests.poll()?.complete() ?: break
            }
        }
    }

    private fun runOutput() {
        // This thread is the final MediaCodec-to-Surface hop for the primary
        // projection display. It only dequeues and releases output buffers, so
        // urgent display scheduling lowers presentation tail latency without
        // competing with PCM decoding or application/session work.
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY) }
        val info = MediaCodec.BufferInfo()
        while (running) {
            val activeDecoder = synchronized(outputLock) {
                val current = decoder
                if (current == null || outputFailure != null) {
                    try {
                        outputLock.wait()
                    } catch (_: InterruptedException) {
                        return
                    }
                    null
                } else {
                    dequeuingOutputFrom = current
                    current
                }
            } ?: continue
            var index = MediaCodec.INFO_TRY_AGAIN_LATER
            var failure: Exception? = null
            val dequeueTimeoutUs = videoPacer?.nextDeadlineNs()?.let { deadline ->
                ((deadline - System.nanoTime()) / 1_000L)
                    .coerceIn(0L, OUTPUT_DEQUEUE_TIMEOUT_US)
            } ?: OUTPUT_DEQUEUE_TIMEOUT_US
            try {
                index = activeDecoder.dequeueOutputBuffer(info, dequeueTimeoutUs)
            } catch (error: Exception) {
                failure = error
            }
            synchronized(outputLock) {
                dequeuingOutputFrom = null
                outputLock.notifyAll()
                if (decoder === activeDecoder) {
                    try {
                        videoPacer?.releaseDue()
                        if (failure != null) throw failure
                        handleOutput(activeDecoder, index, info)
                    } catch (error: Exception) {
                        if (running) {
                            outputFailure = error
                            queue.control(VideoJob.Wake)
                        }
                    }
                }
            }
        }
    }

    private fun nextInputWaitMillis(): Long {
        val now = System.nanoTime()
        var deadline = now + TimeUnit.MILLISECONDS.toNanos(
            videoInputIdleWaitMillis(
                nowNs = now,
                statsStartNs = statsStartNs,
                diagnosticLoggingEnabled = diagnosticLoggingEnabled,
            ),
        )
        if (needsKeyFrame && outputSurface != null) {
            deadline = minOf(deadline, lastKeyFrameRequestNs + KEY_FRAME_REQUEST_INTERVAL_NS)
        }
        if (parkingOutput != null && parkingStartedNs != 0L) {
            deadline = minOf(deadline, parkingStartedNs + PARKING_RETENTION_NS)
        }
        val remainingNs = deadline - now
        if (remainingNs <= 0L) return 0L
        return TimeUnit.NANOSECONDS.toMillis(remainingNs)
            .coerceAtLeast(1L)
            .coerceAtMost(MAX_INPUT_IDLE_WAIT_MS)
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
        awaitingConfigLogged = false
        releaseDecoder()
        val surface = outputSurface ?: return
        val codec = config.codec
        val codecData = config.codecData
        val mime = if (codec == VideoCodec.H265) MediaFormat.MIMETYPE_VIDEO_HEVC
        else MediaFormat.MIMETYPE_VIDEO_AVC
        val csd: ByteArray
        val pps: ByteArray?
        if (codec == VideoCodec.H265) {
            csd = MediaCodecSupport.hevcCodecSpecificData(codecData)
            pps = null
        } else {
            val sets = MediaCodecSupport.avcParameterSets(codecData)
            require(sets.first.isNotEmpty() && sets.second.isNotEmpty()) { "Missing AVC parameter sets" }
            csd = START_CODE + sets.first
            pps = START_CODE + sets.second
        }
        require(csd.isNotEmpty()) { "Missing or invalid video parameter sets" }
        val parameters = VideoParameters.parse(codec, csd)
        fun decoderFormat(performanceHints: Boolean) =
            MediaFormat.createVideoFormat(mime, parameters.width, parameters.height).apply {
                // Let the decoder size its input buffers. Forcing oversized buffers can
                // configure successfully yet break decoding in vendor implementations.
                setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                if (pps != null) setByteBuffer("csd-1", ByteBuffer.wrap(pps))
                // Unspecified VUI fields remain unspecified; do not force full range or BT.709.
                if (parameters.colorStandard != -1) {
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, parameters.colorStandard)
                }
                if (parameters.colorRange != -1) {
                    setInteger(MediaFormat.KEY_COLOR_RANGE, parameters.colorRange)
                }
                if (parameters.colorTransfer != -1) {
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, parameters.colorTransfer)
                }
                if (performanceHints) {
                    val sanitizedFrameRate = frameRate.coerceIn(MIN_VIDEO_FRAME_RATE, MAX_VIDEO_FRAME_RATE)
                    setInteger(MediaFormat.KEY_FRAME_RATE, sanitizedFrameRate)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        setFloat(MediaFormat.KEY_OPERATING_RATE, sanitizedFrameRate.toFloat())
                    }
                }
            }
        var format = decoderFormat(performanceHints = true)
        var next = createDecoder(mime)
        val selectedDecoderName = next.name
        var performanceHintsApplied = true
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                next.codecInfo.getCapabilitiesForType(mime)
                    .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
            ) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            next.configure(format, surface, null, 0)
            next.start()
        } catch (error: Exception) {
            next.release()
            Log.w(
                TAG,
                "video decoder $selectedDecoderName rejected performance hints; " +
                    "retrying the same decoder with base format",
                error,
            )
            performanceHintsApplied = false
            format = decoderFormat(performanceHints = false)
            next = MediaCodec.createByCodecName(selectedDecoderName)
            try {
                next.configure(format, surface, null, 0)
                next.start()
            } catch (fallbackError: Exception) {
                next.release()
                throw fallbackError
            }
        }
        val activeDecoder = next
        configuredDecoderName = selectedDecoderName
        configuredCodec = codec
        cachedInputBuffers = activeDecoder.cachedInputBuffersForAndroid5()
        syncGate = VideoSyncGate(codec)
        pump = CodecDecodePump(object : CodecDecodePump.Port {
            override fun drain() {
                if (outputThread == null) drainOutput(activeDecoder)
            }

            override fun queue(
                bytes: ByteArray,
                offset: Int,
                length: Int,
                presentationTimeUs: Long,
            ): Boolean {
                val index = activeDecoder.dequeueInputBuffer(0)
                if (index < 0) {
                    if (diagnosticLoggingEnabled) inputRetries.incrementAndGet()
                    return false
                }
                val input = checkNotNull(
                    codecBufferAt(cachedInputBuffers, index, activeDecoder::getInputBuffer),
                ) {
                    "Missing video input buffer"
                }
                input.clear()
                check(length <= input.remaining()) {
                    "Video access unit exceeds decoder input capacity"
                }
                input.put(bytes, offset, length)
                activeDecoder.queueInputBuffer(index, 0, length, presentationTimeUs, 0)
                if (diagnosticLoggingEnabled) inputCount.incrementAndGet()
                return true
            }
        }, onReleased = {
            val payload = pendingPayload
            pendingPayload = null
            payload?.close()
        })
        synchronized(outputLock) {
            decoder = activeDecoder
            outputLock.notifyAll()
        }
        Log.i(TAG, "video SPS parameters=$parameters negotiated=${width}x$height inputFormat=$format")
        renderedFrameLogged = false
        submittedFrameLogged = false
        Log.i(
            TAG,
            "video decoder configured name=${activeDecoder.name} mime=$mime " +
                "performanceHints=$performanceHintsApplied outputThread=${outputThread != null}; " +
                "waiting for random access",
        )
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

    private fun processSurfaceDetachRequests() {
        while (true) {
            val request = surfaceDetachRequests.poll() ?: return
            try {
                if (outputSurface === request.surface) {
                    val replacement = synchronized(surfaceRequestLock) { requestedSurface }
                    when {
                        replacement != null && replacement !== request.surface ->
                            changeSurface(replacement)
                        request.park && decoder != null -> parkDecoder()
                        else -> changeSurface(null)
                    }
                }
            } finally {
                request.complete()
            }
        }
    }

    private fun parkDecoder(): Unit = synchronized(outputLock) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            changeSurface(null)
            return
        }
        val codec = decoder ?: run {
            changeSurface(null)
            return
        }
        val parking = parkingOutput ?: createParkingOutput()?.also { parkingOutput = it }
        if (parking == null) {
            changeSurface(null)
            return
        }
        try {
            codec.setOutputSurface(parking.surface)
            outputSurface = parking.surface
            parkingStartedNs = System.nanoTime()
            synchronized(surfaceRequestLock) {
                if (requestedSurface == null) requestedSurface = parking.surface
            }
            Log.i(TAG, "video decoder parked off screen")
        } catch (error: Exception) {
            if (parkingOutput === parking) {
                parkingOutput = null
                parkingStartedNs = 0L
            }
            parking.close()
            Log.w(TAG, "video decoder could not park; releasing it", error)
            changeSurface(null)
        }
    }

    private fun expireParkingIfDue() {
        val parking = parkingOutput ?: return
        if (
            requestedSurface !== parking.surface ||
            System.nanoTime() - parkingStartedNs < PARKING_RETENTION_NS
        ) {
            return
        }
        synchronized(surfaceRequestLock) {
            if (requestedSurface === parking.surface) requestedSurface = null
        }
        changeSurface(null)
        Log.i(TAG, "video decoder parking window expired")
    }

    private fun changeSurface(surface: Surface?): Unit = synchronized(outputLock) {
        if (outputSurface === surface) return
        val previousParking = parkingOutput
        if (surface == null) {
            outputSurface = null
            releaseDecoder()
            closeParkingOutput()
            Log.i(TAG, "video decoder detached from surface")
            return
        }
        val codec = decoder
        if (codec != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                codec.setOutputSurface(surface)
                outputSurface = surface
                if (previousParking?.surface !== surface) parkingStartedNs = 0L
                needsKeyFrame = true
                Log.i(TAG, "video decoder output surface updated")
                return
            } catch (error: Exception) {
                Log.w(TAG, "video decoder output surface update failed; reconfiguring", error)
            }
        }
        releaseDecoder()
        outputSurface = surface
        if (previousParking?.surface !== surface) parkingStartedNs = 0L
        lastConfig?.let(::configureDecoder)
    }

    private fun createParkingOutput(): VideoParkingOutput? =
        try {
            VideoParkingOutput(width, height)
        } catch (error: Exception) {
            Log.w(TAG, "video decoder parking surface unavailable", error)
            null
        }

    private fun closeParkingOutput() {
        parkingOutput?.close()
        parkingOutput = null
        parkingStartedNs = 0L
    }

    private fun feed(frame: VideoJob.Frame) {
        var transferred = false
        try {
            if (decoder == null) {
                if (outputSurface == null) return
                val config = lastConfig
                if (config == null) {
                    // The phone emits its codec config (opcode=1) before the first
                    // frame; frames without one mean it skipped that step (seen with
                    // HEVC). Nudge it instead of dropping frames forever.
                    if (!awaitingConfigLogged) {
                        awaitingConfigLogged = true
                        Log.i(TAG, "video frames without codec config; requesting keyframe")
                    }
                    needsKeyFrame = true
                    return
                }
                configureDecoder(config)
            }
            val activePump = pump ?: return
            val annexB = frame.payload.bytes
            if (syncGate?.accept(annexB, frame.payload.length) != true) {
                // RASL intentionally skipped after CRA does not mean sync was lost.
                if (syncGate?.waitingForRandomAccess == true) {
                    needsKeyFrame = true
                    if (diagnosticLoggingEnabled) syncSkips.incrementAndGet()
                }
                return
            }
            needsKeyFrame = false
            if (!submittedFrameLogged) {
                submittedFrameLogged = true
                Log.i(TAG, "video decoder first random access input bytes=${frame.payload.length}")
            }
            lastPtsUs = maxOf(lastPtsUs + 1, frame.receivedUs)
            activePump.submit(annexB, 0, frame.payload.length, lastPtsUs)
            pendingPayload = frame.payload
            transferred = true
            pendingSinceNs = System.nanoTime()
            activePump.tick()
        } finally {
            if (!transferred) frame.payload.close()
        }
    }

    private fun drainOutput(codec: MediaCodec) {
        val info = outputInfo
        while (running) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (!handleOutput(codec, index, info)) return
        }
    }

    private fun handleOutput(
        codec: MediaCodec,
        index: Int,
        info: MediaCodec.BufferInfo,
    ): Boolean = when {
        index == MediaCodec.INFO_TRY_AGAIN_LATER -> false
        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
            logOutputFormat(codec.outputFormat)
            true
        }
        index >= 0 -> {
            val render = outputSurface != null &&
                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            val monitor = mediaMetricsMonitor
            val renderedNs =
                if (diagnosticLoggingEnabled || monitor != null) System.nanoTime() else 0L
            if (diagnosticLoggingEnabled) {
                outputCount.incrementAndGet()
                updateMaximum(
                    maxOutputAgeUs,
                    renderedNs / 1_000L - info.presentationTimeUs,
                )
            }
            val pacer = videoPacer
            if (pacer == null) {
                releaseVideoOutput(codec, index, render)
            } else {
                pacer.onOutput(codec, index, render)
            }
            if (render) {
                // feed() assigns the System.nanoTime-based arrival as input PTS. This
                // measurement assumes MediaCodec preserves that PTS in BufferInfo.
                monitor?.recordVideoFrameRendered(
                    arrivalNs = info.presentationTimeUs * 1_000L,
                    renderedNs = renderedNs,
                )
            }
            if (render && !renderedFrameLogged) {
                renderedFrameLogged = true
                startupFailures = 0
                startupFailureReported = false
                Log.i(TAG, "video decoder rendered first frame bytes=${info.size}")
            }
            info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0
        }
        else -> false
    }

    private fun releaseVideoOutput(codec: MediaCodec, index: Int, render: Boolean) {
        codec.releaseOutputBuffer(index, render)
        if (!render || outputSurface === parkingOutput?.surface) return
        val now = System.nanoTime()
        if (firstRenderedAtNs == 0L) {
            firstRenderedAtNs = now
            configuredCodec?.let(onFirstFrame)
        }
        recentFrames.record(now)
        if (smoothnessProbe?.active == true) smoothnessProbe.output(now)
    }

    private fun reportStartupFailure(error: Exception) {
        if (renderedFrameLogged) {
            startupFailures = 0
            startupFailureReported = false
            return
        }
        startupFailures++
        if (
            startupFailures < STARTUP_FAILURE_LIMIT ||
            startupFailureReported
        ) {
            return
        }
        val codec = lastConfig?.codec ?: return
        startupFailureReported = true
        runCatching {
            onRepeatedStartupFailure(
                VideoDecoderFailure(
                    streamType = streamType,
                    codec = codec,
                    width = width,
                    height = height,
                    detail = error.message ?: error.javaClass.simpleName,
                ),
            )
        }.onFailure { callbackError ->
            Log.w(TAG, "video decoder failure callback failed", callbackError)
        }
    }

    private fun logVideoStats() {
        val now = System.nanoTime()
        if (now - statsStartNs < VIDEO_STATS_INTERVAL_NS) return
        val inputs = inputCount.getAndSet(0)
        val outputs = outputCount.getAndSet(0)
        val retries = inputRetries.getAndSet(0)
        val skipped = syncSkips.getAndSet(0)
        val maximumAgeUs = maxOutputAgeUs.getAndSet(0L)
        if (inputs + outputs + retries + skipped > 0) {
            val seconds = (now - statsStartNs) / 1e9
            Log.i(TAG, "video stats inputFps=${inputs / seconds} decodedFps=${outputs / seconds} " +
                "inputRetries=$retries syncSkips=$skipped queued=${queue.size} " +
                "maxOutputAgeMs=${maximumAgeUs / 1000} waitingForSync=${syncGate?.waitingForRandomAccess}")
        }
        statsStartNs = now
    }

    private fun logOutputFormat(format: MediaFormat) {
        Log.i(
            TAG,
            "video decoder output format " +
                "size=${format.intOrNull(MediaFormat.KEY_WIDTH)}x" +
                "${format.intOrNull(MediaFormat.KEY_HEIGHT)} " +
                "stride=${format.intOrNull(MediaFormat.KEY_STRIDE)} " +
                "slice=${format.intOrNull(MediaFormat.KEY_SLICE_HEIGHT)} " +
                "standard=${format.intOrNull(MediaFormat.KEY_COLOR_STANDARD)} " +
                "range=${format.intOrNull(MediaFormat.KEY_COLOR_RANGE)} " +
                "transfer=${format.intOrNull(MediaFormat.KEY_COLOR_TRANSFER)}",
        )
    }

    private fun releaseDecoder() {
        val codec = synchronized(outputLock) {
            val current = decoder
            decoder = null
            configuredDecoderName = null
            configuredCodec = null
            if (outputThread != null) awaitOutputDequeue(current)
            videoPacer?.releaseHeld(render = false)
            current
        }
        pump?.clear()
        pump = null
        syncGate = null
        cachedInputBuffers = null
        if (codec != null) {
            needsKeyFrame = true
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

    private fun awaitOutputDequeue(codec: MediaCodec?) {
        if (codec == null) return
        val deadlineNs =
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(OUTPUT_THREAD_EXIT_WAIT_MS)
        var interrupted = false
        while (dequeuingOutputFrom === codec) {
            val remainingNs = deadlineNs - System.nanoTime()
            if (remainingNs <= 0L) {
                Log.w(TAG, "video output dequeue did not finish before codec release")
                break
            }
            try {
                outputLock.wait(
                    TimeUnit.NANOSECONDS.toMillis(remainingNs).coerceAtLeast(1L),
                )
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val OUTPUT_DEQUEUE_TIMEOUT_US = 100_000L
        const val OUTPUT_THREAD_EXIT_WAIT_MS = 500L
        const val MAX_INPUT_IDLE_WAIT_MS = 5_000L
        const val INPUT_STALL_NS = 2_000_000_000L
        const val KEY_FRAME_REQUEST_INTERVAL_NS = 2_000_000_000L
        const val PARKING_RETENTION_NS = 15_000_000_000L
        const val VIDEO_STATS_INTERVAL_NS = 5_000_000_000L
        const val STARTUP_FAILURE_LIMIT = 3
        const val MIN_VIDEO_FRAME_RATE = 15
        const val MAX_VIDEO_FRAME_RATE = 60
        val START_CODE = byteArrayOf(0x00, 0x00, 0x00, 0x01)
    }
}

private fun updateMaximum(target: AtomicLong, value: Long) {
    var previous = target.get()
    while (value > previous && !target.compareAndSet(previous, value)) {
        previous = target.get()
    }
}

internal fun videoInputIdleWaitMillis(
    nowNs: Long,
    statsStartNs: Long,
    diagnosticLoggingEnabled: Boolean,
): Long {
    if (!diagnosticLoggingEnabled) return 5_000L
    val remainingNs = statsStartNs + 5_000_000_000L - nowNs
    if (remainingNs <= 0L) return 0L
    return TimeUnit.NANOSECONDS.toMillis(remainingNs)
        .coerceAtLeast(1L)
        .coerceAtMost(5_000L)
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

/** Decodes AAC-LC/Opus to PCM and plays it, or plays wired LPCM directly. */
private class AudioRenderer(
    val format: AudioFormat,
    val role: AudioStreamRole,
    private val legacyStreamType: Int?,
    private val advancedAudioChannelMapping: Boolean,
    private val downmixToMono: Boolean,
    private val mainMediaAudioBufferDurationMs: Int,
    mediaMetricsMonitor: MediaMetricsMonitor?,
    diagnosticLoggingEnabled: Boolean,
    private val mediaDucking: MediaDucking,
) : Closeable {
    private val queue = PooledAudioPacketQueue(MAX_QUEUED_PACKETS)
    private val retentionGate = AudioRetentionGate()
    @Volatile private var running = true
    private var codec: MediaCodec? = null
    private var cachedInputBuffers: Array<ByteBuffer>? = null
    private var cachedOutputBuffers: Array<ByteBuffer>? = null
    @Volatile private var track: AudioTrack? = null
    private var trackSessionId = 0
    private val outputInfo = MediaCodec.BufferInfo()
    private var pendingPayload: AudioPayload? = null
    private val pump = CodecDecodePump(object : CodecDecodePump.Port {
        override fun drain() {
            codec?.let(::drainCodec)
        }

        override fun queue(
            bytes: ByteArray,
            offset: Int,
            length: Int,
            presentationTimeUs: Long,
        ): Boolean = feedCodec(bytes, offset, length, presentationTimeUs)
    }) {
        pendingPayload?.close()
        pendingPayload = null
    }
    @Volatile private var playbackStarted = false
    private var retentionApplied = false
    private var prebufferBytes = 0
    @Volatile private var startThresholdBytes = 0
    @Volatile private var initialStartThresholdBytes = 0
    private var fadeApplied = false
    private var droppedPacketsLogged = false
    private var firstAacPayloadLogged = false
    private var firstOpusShortPacketLogged = false
    private var firstInputQueuedLogged = false
    private var inputQueued = 0
    private var inputDropped = 0
    private var outputBuffers = 0
    private var firstPcmLogged = false
    private val outputChannelCount = when {
        format.channels < 2 -> 1
        downmixToMono -> 1
        else -> 2
    }
    private val frameBytes = outputChannelCount * BYTES_PER_PCM_16_SAMPLE
    private var monoDownmixScratch = ByteArray(0)
    private val bufferedMainMedia = role == AudioStreamRole.MAIN_MEDIA
    private var bufferProgress = AudioBufferProgress(frameBytes)
    private var underrunsAtPlaybackStart = 0
    private var trackBytesPerFrame = 0
    private var audioMetrics: AudioTrackMetrics? = null
    private val outputWriteStats =
        if (diagnosticLoggingEnabled) AudioOutputWriteStats(System.nanoTime()) else null
    @Volatile private var mediaMetricsMonitor = mediaMetricsMonitor
    private val thread = Thread(::run, "projection-audio").apply { isDaemon = true }
    private var rebufferCount = 0

    val diagnosticChannel: Int? get() = legacyStreamType

    fun diagnosticUnderruns(): Int? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        runCatching { track?.underrunCount }.getOrNull()
    } else null

    fun start() {
        val firstStart = retentionGate.startOrResume()
        if (firstStart) {
            thread.start()
        }
    }

    fun canRetainForReconnect(): Boolean = bufferedMainMedia

    fun retainForReconnect() {
        retentionGate.requestRetention(bufferedMainMedia)
    }

    fun submit(payload: AudioPayload, sample: Int) {
        val accepted = retentionGate.admit { queue.offer(payload, sample) }
        if (!accepted) {
            payload.close()
            val logDrop =
                retentionGate.shouldReportQueueFull() && !droppedPacketsLogged
            if (logDrop) {
                droppedPacketsLogged = true
                Log.w(TAG, "audio queue full; dropping newest packets to bound latency")
            }
        }
    }

    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        mediaMetricsMonitor = monitor
    }

    override fun close() {
        retentionGate.close()
        running = false
        thread.interrupt()
    }

    private fun run() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        } catch (error: SecurityException) {
            Log.w(TAG, "audio thread priority unavailable", error)
        }
        var recoveryAttempts = 0
        while (running) {
            try {
                configureDecoder()
                createTrack()
                recoveryAttempts = 0
                playbackLoop()
            } catch (_: InterruptedException) {
                break
            } catch (error: Exception) {
                if (!running) break
                recoveryAttempts++
                if (recoveryAttempts <= MAX_LOGGED_RECOVERIES ||
                    recoveryAttempts % RECOVERY_LOG_INTERVAL == 0
                ) {
                    Log.w(
                        TAG,
                        "audio renderer lost codec/track; recreating attempt=$recoveryAttempts",
                        error,
                    )
                }
                release()
                resetForRecovery()
                try {
                    Thread.sleep(RECOVERY_BACKOFF_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        release()
    }

    private fun configureDecoder() {
        when (format.codec) {
            AudioCodecKind.AAC_LC -> configureCodec(MediaFormat.MIMETYPE_AUDIO_AAC)
            AudioCodecKind.OPUS -> configureCodec(MediaFormat.MIMETYPE_AUDIO_OPUS)
            AudioCodecKind.LPCM -> Unit
        }
    }

    private fun playbackLoop() {
        while (running) {
            applyRetentionState()
            if (retentionApplied) {
                Thread.sleep(CODEC_POLL_MS)
                continue
            }
            pump.tick()
            if (pump.hasPending) {
                Thread.sleep(CODEC_POLL_MS)
                continue
            }
            queue.poll(CODEC_POLL_MS)?.let { slot ->
                try {
                    handle(requireNotNull(slot.payload), slot.sample)
                } finally {
                    queue.release(slot)
                }
            }
            maintainPlaybackBuffer()
        }
    }

    private fun resetForRecovery() {
        playbackStarted = false
        retentionApplied = false
        prebufferBytes = 0
        startThresholdBytes = 0
        initialStartThresholdBytes = 0
        fadeApplied = false
        droppedPacketsLogged = false
        firstAacPayloadLogged = false
        firstOpusShortPacketLogged = false
        firstInputQueuedLogged = false
        inputQueued = 0
        inputDropped = 0
        outputBuffers = 0
        firstPcmLogged = false
        bufferProgress = AudioBufferProgress(frameBytes)
        underrunsAtPlaybackStart = 0
        trackBytesPerFrame = 0
        audioMetrics = null
        trackSessionId = 0
        rebufferCount = 0
    }

    private fun applyRetentionState() {
        val shouldRetain = retentionGate.applyTransition(queue::clear) ?: return
        retentionApplied = shouldRetain
        if (shouldRetain) {
            pump.clear()
            val output = track
            if (output != null && playbackStarted) {
                runCatching { output.pause() }
                    .onFailure { Log.w(TAG, "audio output pause failed during retention", it) }
            }
            if (output != null) {
                runCatching { output.flush() }
                    .onFailure { Log.w(TAG, "audio output flush failed during retention", it) }
            }
            codec?.let { decoder ->
                runCatching { decoder.flush() }
                    .onFailure { Log.w(TAG, "audio decoder flush failed during retention", it) }
            }
            playbackStarted = false
            prebufferBytes = 0
            startThresholdBytes = initialStartThresholdBytes
            resetPlaybackAccounting()
            fadeApplied = false
            Log.i(
                TAG,
                "audio renderer paused for retention type=${format.payloadType} " +
                    "bufferedBytes=$prebufferBytes resumeBytes=$startThresholdBytes",
            )
        } else {
            Log.i(
                TAG,
                "resuming retained main audio renderer type=${format.payloadType} " +
                    "bufferedBytes=$prebufferBytes startBytes=$startThresholdBytes",
            )
        }
    }

    private fun resetPlaybackAccounting() {
        bufferProgress = AudioBufferProgress(frameBytes)
        audioMetrics?.reset()
    }

    private fun configureCodec(mime: String) {
        val mediaFormat = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, mime)
            setInteger(MediaFormat.KEY_SAMPLE_RATE, format.sampleRate)
            setInteger(MediaFormat.KEY_CHANNEL_COUNT, format.channels)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                // AirPlay supplies raw MPEG-4 AAC access units. Configure the decoder with
                // AudioSpecificConfig and submit the bounded raw unit; marking it as ADTS while
                // also supplying CSD causes older SoftAAC decoders to reject every frame.
                setByteBuffer("csd-0", ByteBuffer.wrap(aacAudioSpecificConfig()))
            } else {
                setByteBuffer("csd-0", ByteBuffer.wrap(opusHead()))
                setByteBuffer("csd-1", ByteBuffer.wrap(opusCodecDelay()))
                setByteBuffer("csd-2", ByteBuffer.wrap(opusSeekPreRoll()))
            }
        }
        if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
            Log.i(
                TAG,
                "audio AAC config rate=${format.sampleRate} channels=${format.channels} " +
                    "csd0=${aacAudioSpecificConfig().toHexString()}",
            )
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
            cachedInputBuffers = null
            cachedOutputBuffers = null
            Log.e(TAG, "audio decoder configuration failed mime=$mime", error)
            null
        }
    }

    private fun createTrack() {
        val encoding = AndroidAudioFormat.ENCODING_PCM_16BIT
        val trackChannelCount = outputChannelCount
        val channelMask = if (trackChannelCount == 2) AndroidAudioFormat.CHANNEL_OUT_STEREO
        else AndroidAudioFormat.CHANNEL_OUT_MONO
        val minBuffer = AudioTrack.getMinBufferSize(format.sampleRate, channelMask, encoding)
        if (minBuffer <= 0) {
            Log.e(TAG, "AudioTrack buffer size unavailable rate=${format.sampleRate} channels=${format.channels}")
            return
        }
        val plan = MainMediaAudioBuffer.plan(
            isMainMedia = bufferedMainMedia,
            durationMs = mainMediaAudioBufferDurationMs,
            sampleRate = format.sampleRate,
            channelCount = trackChannelCount,
            minBufferBytes = minBuffer,
        )
        val bufferBytes = plan.trackBufferBytes
        startThresholdBytes = plan.startBytes
        track = createOutputTrack(channelMask, encoding, bufferBytes)
        // AudioTrack consumes 16-bit PCM, so frame size follows the channel mask configured above.
        trackBytesPerFrame = trackChannelCount * BYTES_PER_PCM_16_SAMPLE
        audioMetrics = if (bufferedMainMedia) AudioTrackMetrics(format.sampleRate, trackBytesPerFrame) else null
        trackSessionId = requireNotNull(track).audioSessionId
        if (bufferedMainMedia) {
            val capacity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    requireNotNull(track).bufferSizeInFrames * trackBytesPerFrame
                }.getOrDefault(0)
            } else {
                bufferBytes
            }
            startThresholdBytes = MainMediaAudioBuffer.startBytesFor(
                planned = plan.startBytes,
                actualCapacity = capacity,
                chunkBytes = PREBUFFER_WRITE_CHUNK_BYTES,
                frameBytes = trackBytesPerFrame,
            )
            initialStartThresholdBytes = startThresholdBytes
        }
        Log.i(
            TAG,
            "audio track prepared type=${format.payloadType} session=$trackSessionId " +
                "audioType=${format.audioType} " +
                "codec=${format.codec} " +
                "rate=${format.sampleRate} channels=${format.channels} " +
                "outputChannels=$trackChannelCount downmixToMono=$downmixToMono " +
                "bufferBytes=$bufferBytes" +
                if (bufferedMainMedia) {
                    " startBytes=$startThresholdBytes" +
                        " configuredDurationMs=${MainMediaAudioBuffer.sanitizeDurationMs(mainMediaAudioBufferDurationMs)}"
                } else {
                    ""
                },
        )
    }

    @Suppress("DEPRECATION")
    private fun createOutputTrack(channelMask: Int, encoding: Int, bufferBytes: Int): AudioTrack {
        legacyStreamType?.let { stream ->
            return AudioTrack(stream, format.sampleRate, channelMask, encoding, bufferBytes, AudioTrack.MODE_STREAM)
        }
        val attributes = audioAttributes()
        val audioFormat = AndroidAudioFormat.Builder()
            .setEncoding(encoding)
            .setSampleRate(format.sampleRate)
            .setChannelMask(channelMask)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } else {
            AudioTrack(attributes, audioFormat, bufferBytes, AudioTrack.MODE_STREAM, 0)
        }
    }

    private fun monoDownmix(source: ByteBuffer): ByteBuffer {
        val needed = Pcm16MonoDownmix.outputBytes(source.remaining())
        if (monoDownmixScratch.size < needed) monoDownmixScratch = ByteArray(needed)
        Pcm16MonoDownmix.convert(source, monoDownmixScratch, needed)
        return ByteBuffer.wrap(monoDownmixScratch, 0, needed)
    }

    private fun aacAudioSpecificConfig(): ByteArray {
        val frequencyIndex = MediaCodecSupport.aacFrequencyIndex(format.sampleRate)
        val value = (AAC_OBJECT_TYPE_LC shl 11) or
            (frequencyIndex shl 7) or
            (format.channels.coerceIn(1, 7) shl 3)
        return byteArrayOf((value ushr 8).toByte(), value.toByte())
    }

    private fun audioAttributes(): AudioAttributes {
        val mode = if (advancedAudioChannelMapping) {
            AudioChannelMappingMode.AUTOMOTIVE_BUS
        } else {
            AudioChannelMappingMode.MOBILE_COMPATIBLE
        }
        val selection = AudioChannelMapper.map(
            audioType = format.audioType,
            role = role,
            mode = mode,
        )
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
                        "mode=$mode channel=${selection.channel} " +
                        "usage=$usage contentType=$contentType",
                )
            }
    }

    private fun usageFor(channel: AudioChannel): Int = when (channel) {
        AudioChannel.MEDIA -> AudioAttributes.USAGE_MEDIA
        AudioChannel.PHONE -> AudioAttributes.USAGE_VOICE_COMMUNICATION
        AudioChannel.ASSISTANT ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes.USAGE_ASSISTANT
            } else {
                AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
            }
        AudioChannel.NAVIGATION -> AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
    }

    private fun contentTypeFor(contentType: AudioContentType): Int = when (contentType) {
        AudioContentType.MUSIC -> AudioAttributes.CONTENT_TYPE_MUSIC
        AudioContentType.SPEECH -> AudioAttributes.CONTENT_TYPE_SPEECH
    }

    /** Minimal OpusHead CSD for the mono 48 kHz negotiated Opus stream. */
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

    private fun handle(payload: AudioPayload, sample: Int) {
        val timestampUs = sampleTimestampUs(sample)
        val payloadSize = payload.length
        if (payloadSize <= 0) {
            payload.close()
            return
        }
        when (format.codec) {
            AudioCodecKind.LPCM -> {
                try {
                    val pcm = ByteBuffer.wrap(payload.bytes, 0, payloadSize)
                    Pcm16Buffer.swapEndian(pcm)
                    writePcm(pcm)
                } finally {
                    payload.close()
                }
            }
            AudioCodecKind.AAC_LC -> {
                if (!firstAacPayloadLogged) {
                    firstAacPayloadLogged = true
                    Log.i(
                        TAG,
                        "audio AAC access unit bytes=$payloadSize",
                    )
                }
                pendingPayload = payload
                pump.submit(
                    bytes = payload.bytes,
                    offset = 0,
                    length = payloadSize,
                    presentationTimeUs = timestampUs,
                )
            }
            AudioCodecKind.OPUS -> {
                if (payloadSize < MIN_OPUS_PACKET_BYTES) {
                    if (!firstOpusShortPacketLogged) {
                        firstOpusShortPacketLogged = true
                        Log.i(
                            TAG,
                            "audio Opus skipping short packet bytes=$payloadSize",
                        )
                    }
                    payload.close()
                    return
                }
                pendingPayload = payload
                pump.submit(
                    bytes = payload.bytes,
                    offset = 0,
                    length = payloadSize,
                    presentationTimeUs = timestampUs,
                )
            }
        }
    }

    private fun sampleTimestampUs(sample: Int): Long =
        (sample.toLong() and 0xffff_ffffL) * 1_000_000L / format.sampleRate

    private fun feedCodec(
        payload: ByteArray,
        offset: Int,
        length: Int,
        presentationTimeUs: Long,
    ): Boolean {
        val codec = codec ?: return true
        val index = codec.dequeueInputBuffer(0)
        if (index < 0) return false
        val input = checkNotNull(
            codecBufferAt(cachedInputBuffers, index, codec::getInputBuffer),
        )
        input.clear()
        val inputSize = length
        if (inputSize <= input.remaining()) {
            input.put(payload, offset, length)
            codec.queueInputBuffer(index, 0, inputSize, presentationTimeUs, 0)
            inputQueued++
            if (!firstInputQueuedLogged) {
                firstInputQueuedLogged = true
                Log.i(
                    TAG,
                    "audio decoder first input codec=${format.codec} bytes=$inputSize",
                )
            }
        } else {
            codec.queueInputBuffer(index, 0, 0, 0, 0)
            inputDropped++
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun drainCodec(codec: MediaCodec) {
        val info = outputInfo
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
                        outputBuffers++
                        if (outputBuffers == 1 || outputBuffers % DECODED_BUFFER_LOG_INTERVAL == 0) {
                            Log.i(
                                TAG,
                                "audio decoder output codec=${format.codec} " +
                                    "buffers=$outputBuffers bytes=$size " +
                                    "queued=$inputQueued dropped=$inputDropped",
                            )
                        }
                    }
                    try {
                        if (size > 0) {
                            val output = codecBufferAt(
                                cachedOutputBuffers,
                                index,
                                codec::getOutputBuffer,
                            )
                            if (output != null) {
                                output.limit(info.offset + size)
                                output.position(info.offset)
                                writePcm(output)
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
        }
    }

    private fun writePcm(source: ByteBuffer) {
        val track = track ?: return
        var data = if (downmixToMono && format.channels >= 2) monoDownmix(source) else source
        if (!fadeApplied) {
            fadeApplied = true
            data = Pcm16Buffer.fadeIn(data, maxOf(1, format.sampleRate / 100))
        }
        val length = data.remaining()
        if (bufferedMainMedia && length > 0) {
            val now = System.nanoTime()
            val blockNanos = length.toLong() * 1_000_000_000L /
                (format.sampleRate.toLong() * frameBytes)
            val startGain = mediaDucking.gain(now)
            val endGain = mediaDucking.gain(now + blockNanos)
            if (startGain < 1f || endGain < 1f) {
                data = Pcm16Buffer.scale(data, startGain, endGain, frameBytes)
            }
        }
        if (!firstPcmLogged && length > 0) {
            firstPcmLogged = true
            Log.i(
                TAG,
                "audio first PCM type=${format.payloadType} bytes=$length direct=${source.isDirect}",
            )
        }
        var written = 0
        while (written < length && running) {
            val writeLength = if (playbackStarted) {
                length - written
            } else {
                minOf(length - written, PREBUFFER_WRITE_CHUNK_BYTES)
            }
            // ByteBuffer output is public since API 21. Keep codec memory until write completes.
            val writeStartNs = outputWriteStats?.let { System.nanoTime() }
            val count = if (bufferedMainMedia && !playbackStarted) {
                track.write(data, writeLength, AudioTrack.WRITE_NON_BLOCKING)
            } else if (data.hasArray()) {
                @Suppress("DEPRECATION")
                track.write(data.array(), data.arrayOffset() + data.position(), writeLength).also {
                    if (it > 0) data.position(data.position() + it)
                }
            } else {
                track.write(data, writeLength, AudioTrack.WRITE_BLOCKING)
            }
            bufferProgress.written(count)
            if (writeStartNs != null) {
                val writeEndNs = System.nanoTime()
                outputWriteStats.record(
                    nowNs = writeEndNs,
                    requestedBytes = writeLength,
                    resultBytes = count,
                    elapsedNs = writeEndNs - writeStartNs,
                    queuedBytes = bufferProgress.queuedBytes(track.playbackHeadPosition),
                )?.let { snapshot ->
                    Log.i(
                        TAG,
                        "audio output stats type=${format.payloadType} session=$trackSessionId " +
                            "intervalMs=${snapshot.elapsedNs / NANOS_PER_MILLISECOND} " +
                            "calls=${snapshot.calls} requested=${snapshot.requestedBytes} " +
                            "written=${snapshot.writtenBytes} short=${snapshot.shortWrites} " +
                            "zero=${snapshot.zeroWrites} errors=${snapshot.errorWrites} " +
                            "writeAvgUs=${snapshot.averageWriteUs} " +
                            "writeMaxUs=${snapshot.maximumWriteUs} " +
                            "queuedBytes=${snapshot.latestQueuedBytes} " +
                            "queuedMaxBytes=${snapshot.maximumQueuedBytes}",
                    )
                }
            }
            if (count == 0 && !playbackStarted && prebufferBytes > 0) {
                startPlayback(track)
                continue
            }
            if (count <= 0) break
            written += count
            audioMetrics?.let { accounting ->
                accounting.written(count)
                mediaMetricsMonitor?.let { accounting.record(it, track, playbackStarted) }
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
        underrunsAtPlaybackStart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { track.underrunCount }.getOrDefault(0)
        } else {
            0
        }
        Log.i(
            TAG,
            "audio playback started type=${format.payloadType} session=$trackSessionId " +
                "bufferedBytes=$prebufferBytes",
        )
    }

    private fun maintainPlaybackBuffer() {
        val output = track ?: return
        if (!bufferedMainMedia || !playbackStarted || !queue.isEmpty() || pump.hasPending) return
        runCatching {
            val underrun = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                output.underrunCount > underrunsAtPlaybackStart
            if (bufferProgress.shouldRebuffer(
                    isMainMedia = true,
                    playing = playbackStarted,
                    underrunSinceStart = underrun,
                    compressedQueueEmpty = queue.isEmpty(),
                    rawHead = output.playbackHeadPosition,
                )
            ) {
                rebufferCount++
                Log.i(
                    TAG,
                    "audio underrun observed type=${format.payloadType} session=$trackSessionId " +
                        "count=$rebufferCount; " +
                        "continuing AudioTrack recovery",
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    underrunsAtPlaybackStart = output.underrunCount
                }
            }
        }
    }

    @Synchronized
    private fun release() {
        queue.clear()
        pump.clear()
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
        const val TAG = "geekplay-usb"
        const val AAC_OBJECT_TYPE_LC = 2
        const val MIN_OPUS_PACKET_BYTES = 4
        const val OPUS_CODEC_DELAY_NANOS = 6_500_000L
        const val OPUS_SEEK_PRE_ROLL_NANOS = 80_000_000L
        const val CODEC_POLL_MS = 2L
        const val RECOVERY_BACKOFF_MS = 500L
        const val MAX_LOGGED_RECOVERIES = 3
        const val RECOVERY_LOG_INTERVAL = 10
        const val MAX_QUEUED_PACKETS = 64
        const val MIN_TRACK_BUFFER_BYTES = 16 * 1024
        const val MIN_START_BUFFER_BYTES = 4 * 1024
        const val PREBUFFER_WRITE_CHUNK_BYTES = 2 * 1024
        const val DECODED_BUFFER_LOG_INTERVAL = 1_500
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val BYTES_PER_PCM_16_SAMPLE = 2
    }
}

private fun ByteArray.toHexString(): String =
    joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

internal fun videoFrameAgeLimitNanos(sdkInt: Int): Long =
    if (sdkInt <= Build.VERSION_CODES.O_MR1) {
        LEGACY_VIDEO_FRAME_AGE_NS
    } else {
        DEFAULT_VIDEO_FRAME_AGE_NS
    }

private const val DEFAULT_VIDEO_FRAME_AGE_NS = 250_000_000L
private const val LEGACY_VIDEO_FRAME_AGE_NS = 1_000_000_000L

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
