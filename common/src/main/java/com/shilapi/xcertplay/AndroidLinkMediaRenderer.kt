package com.shilapi.xcertplay

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.shilapi.xcertplay.androidlink.AndroidLinkProjectionListener
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class AndroidLinkMediaRenderer(
    private val onFirstFrameRendered: (sessionGeneration: Int) -> Unit,
    private val onFailure: (sessionGeneration: Int, error: Throwable) -> Unit,
) : AndroidLinkProjectionListener, Closeable {
    private val closed = AtomicBoolean(false)
    private val sessionGeneration = AtomicInteger(0)
    private val renderGeneration = AtomicInteger(0)
    private val audioGeneration = AtomicInteger(0)
    private val videoQueue = LinkedBlockingDeque<VideoFrame>(MAX_VIDEO_QUEUE_SIZE)
    private val audioQueue = LinkedBlockingDeque<AudioFrame>(MAX_AUDIO_QUEUE_SIZE)
    private val videoWorker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "android-link-video").apply { isDaemon = true }
    }
    private val audioWorker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "android-link-audio").apply { isDaemon = true }
    }
    private val videoLock = Any()
    private val audioLock = Any()
    @Volatile private var surface: Surface? = null
    @Volatile private var videoFormat: VideoFormat? = null
    @Volatile private var videoCodec: MediaCodec? = null
    @Volatile private var audioFormat: AudioRendererFormat? = null
    @Volatile private var audioRenderer: AudioRenderer? = null
    private var activeAudioFormat: AudioRendererFormat? = null
    private var firstFrameRendered = false
    @Volatile private var waitingForVideoKeyFrame = false

    init {
        videoWorker.execute(::videoLoop)
        audioWorker.execute(::audioLoop)
    }

    fun setSurface(surface: Surface?) {
        synchronized(videoLock) {
            if (this.surface === surface) return
            this.surface = surface
            releaseVideoCodec()
            if (surface != null) configureVideoCodec()
        }
    }

    override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
        synchronized(videoLock) {
            renderGeneration.incrementAndGet()
            videoQueue.clear()
            waitingForVideoKeyFrame = false
            videoFormat = VideoFormat(mimeType, width, height)
            releaseVideoCodec()
            configureVideoCodec()
        }
    }

    override fun onVideoData(data: ByteArray) {
        if (closed.get() || data.isEmpty()) return
        val session = sessionGeneration.get()
        val generation = renderGeneration.get()
        if (waitingForVideoKeyFrame && !containsH264Idr(data)) return
        val frame = VideoFrame(session, generation, data)
        if (!videoQueue.offerLast(frame)) {
            videoQueue.clear()
            waitingForVideoKeyFrame = true
            if (!containsH264Idr(data)) return
            waitingForVideoKeyFrame = false
            videoQueue.offerLast(frame)
        } else if (waitingForVideoKeyFrame) {
            waitingForVideoKeyFrame = false
        }
    }

    override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) {
        audioFormat = AudioRendererFormat(mimeType, sampleRate, channelCount)
        audioGeneration.incrementAndGet()
        audioQueue.clear()
    }

    override fun onAudioData(audioType: Int, data: ByteArray) {
        if (closed.get() || data.isEmpty()) return
        val frame = AudioFrame(sessionGeneration.get(), audioGeneration.get(), data)
        if (!audioQueue.offerLast(frame)) {
            audioQueue.clear()
            audioQueue.offerLast(frame)
        }
    }

    override fun onProjectionStopped() {
        sessionGeneration.incrementAndGet()
        renderGeneration.incrementAndGet()
        audioGeneration.incrementAndGet()
        videoQueue.clear()
        audioQueue.clear()
        waitingForVideoKeyFrame = false
        synchronized(videoLock) {
            releaseVideoCodec()
            videoFormat = null
        }
        synchronized(audioLock) {
            audioRenderer?.close()
            audioRenderer = null
            activeAudioFormat = null
            audioFormat = null
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sessionGeneration.incrementAndGet()
        renderGeneration.incrementAndGet()
        audioGeneration.incrementAndGet()
        videoWorker.shutdownNow()
        audioWorker.shutdownNow()
        videoQueue.clear()
        audioQueue.clear()
        synchronized(videoLock) {
            releaseVideoCodec()
            surface = null
        }
        synchronized(audioLock) {
            audioRenderer?.close()
            audioRenderer = null
            activeAudioFormat = null
            audioFormat = null
        }
    }

    private fun videoLoop() {
        while (!closed.get()) {
            val frame = try {
                videoQueue.takeFirst()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
            try {
                if (
                    frame.sessionGeneration != sessionGeneration.get() ||
                    frame.renderGeneration != renderGeneration.get()
                ) {
                    continue
                }
                synchronized(videoLock) {
                    if (
                        frame.sessionGeneration != sessionGeneration.get() ||
                        frame.renderGeneration != renderGeneration.get()
                    ) {
                        return@synchronized
                    }
                    val codec = videoCodec ?: configureVideoCodec() ?: return@synchronized
                    val inputIndex = codec.dequeueInputBuffer(VIDEO_DEQUEUE_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex) ?: return@synchronized
                        input.clear()
                        if (frame.data.size > input.remaining()) {
                            throw IllegalStateException(
                                "ICCOA video access unit exceeds decoder input capacity",
                            )
                        }
                        input.put(frame.data)
                        codec.queueInputBuffer(
                            inputIndex,
                            0,
                            frame.data.size,
                            System.nanoTime() / 1_000L,
                            0,
                        )
                    }
                    drainVideo(codec, frame.sessionGeneration)
                }
            } catch (error: Throwable) {
                val currentFailure = synchronized(videoLock) {
                    if (
                        frame.sessionGeneration != sessionGeneration.get() ||
                        frame.renderGeneration != renderGeneration.get()
                    ) {
                        false
                    } else {
                        renderGeneration.incrementAndGet()
                        videoQueue.clear()
                        releaseVideoCodec()
                        true
                    }
                }
                if (currentFailure && !closed.get()) {
                    onFailure(frame.sessionGeneration, error)
                }
            }
        }
    }

    private fun audioLoop() {
        while (!closed.get()) {
            val frame = try {
                audioQueue.takeFirst()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
            try {
                if (
                    frame.sessionGeneration != sessionGeneration.get() ||
                    frame.audioGeneration != audioGeneration.get()
                ) {
                    continue
                }
                val format = audioFormat ?: continue
                synchronized(audioLock) {
                    if (
                        frame.sessionGeneration != sessionGeneration.get() ||
                        frame.audioGeneration != audioGeneration.get()
                    ) {
                        return@synchronized
                    }
                    if (audioRenderer == null || activeAudioFormat != format) {
                        audioRenderer?.close()
                        audioRenderer = AudioRenderer(
                            format.mimeType,
                            format.sampleRate,
                            format.channelCount,
                        )
                        activeAudioFormat = format
                    }
                    requireNotNull(audioRenderer).write(frame.data)
                }
            } catch (error: Throwable) {
                val currentFailure = synchronized(audioLock) {
                    if (
                        frame.sessionGeneration != sessionGeneration.get() ||
                        frame.audioGeneration != audioGeneration.get()
                    ) {
                        false
                    } else {
                        audioGeneration.incrementAndGet()
                        audioQueue.clear()
                        audioRenderer?.close()
                        audioRenderer = null
                        activeAudioFormat = null
                        true
                    }
                }
                if (currentFailure && !closed.get()) {
                    onFailure(frame.sessionGeneration, error)
                }
            }
        }
    }

    private fun configureVideoCodec(): MediaCodec? {
        if (closed.get()) return null
        videoCodec?.let { return it }
        val output = surface ?: return null
        val format = videoFormat ?: return null
        val codecSessionGeneration = sessionGeneration.get()
        var candidate: MediaCodec? = null
        return try {
            val codec = MediaCodec.createDecoderByType(format.mimeType)
            candidate = codec
            codec.configure(
                MediaFormat.createVideoFormat(
                    format.mimeType,
                    format.width,
                    format.height,
                ),
                output,
                null,
                0,
            )
            codec.start()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                codec.setOnFrameRenderedListener(
                    { renderedCodec, _, _ ->
                        val notify = synchronized(videoLock) {
                            if (videoCodec !== renderedCodec || firstFrameRendered) {
                                false
                            } else {
                                firstFrameRendered = true
                                true
                            }
                        }
                        if (notify) onFirstFrameRendered(codecSessionGeneration)
                    },
                    null,
                )
            }
            videoCodec = codec
            codec
        } catch (error: Throwable) {
            candidate?.let { codec ->
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
            onFailure(codecSessionGeneration, error)
            null
        }
    }

    private fun drainVideo(codec: MediaCodec, frameSessionGeneration: Int) {
        val info = MediaCodec.BufferInfo()
        while (!closed.get()) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    Log.i(TAG, "ICCOA video output ${codec.outputFormat}")
                index >= 0 -> {
                    codec.releaseOutputBuffer(index, true)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M && !firstFrameRendered) {
                        firstFrameRendered = true
                        onFirstFrameRendered(frameSessionGeneration)
                    }
                }
                else -> return
            }
        }
    }

    private fun releaseVideoCodec() {
        videoCodec?.let { codec ->
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
        videoCodec = null
        firstFrameRendered = false
    }

    private data class VideoFormat(
        val mimeType: String,
        val width: Int,
        val height: Int,
    )

    private data class VideoFrame(
        val sessionGeneration: Int,
        val renderGeneration: Int,
        val data: ByteArray,
    )

    private data class AudioRendererFormat(
        val mimeType: String,
        val sampleRate: Int,
        val channelCount: Int,
    )

    private data class AudioFrame(
        val sessionGeneration: Int,
        val audioGeneration: Int,
        val data: ByteArray,
    )

    internal fun isCurrentSession(generation: Int): Boolean =
        !closed.get() && generation == sessionGeneration.get()

    private class AudioRenderer(
        private val mimeType: String,
        sampleRate: Int,
        channelCount: Int,
    ) : Closeable {
        private val sampleRate = sampleRate.coerceAtLeast(8_000)
        private val outputChannelCount = if (channelCount <= 1) 1 else 2
        private val channelMask = if (outputChannelCount == 1) {
            AudioFormat.CHANNEL_OUT_MONO
        } else {
            AudioFormat.CHANNEL_OUT_STEREO
        }
        private val audioTrack: AudioTrack
        private val decoder: MediaCodec?

        init {
            val minimumBuffer = AudioTrack.getMinBufferSize(
                this.sampleRate,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(this.sampleRate / 5)
            val createdTrack = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
                AudioFormat.Builder()
                    .setSampleRate(this.sampleRate)
                    .setChannelMask(channelMask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
                minimumBuffer,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE,
            )
            var createdDecoder: MediaCodec? = null
            try {
                createdTrack.play()
                createdDecoder = if (mimeType.equals(MediaFormat.MIMETYPE_AUDIO_RAW, true)) {
                    null
                } else {
                    val codec = MediaCodec.createDecoderByType(mimeType)
                    createdDecoder = codec
                    val format = MediaFormat.createAudioFormat(
                        mimeType,
                        this.sampleRate,
                        outputChannelCount,
                    )
                    if (mimeType.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true)) {
                        format.setInteger(
                            MediaFormat.KEY_AAC_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AACObjectLC,
                        )
                        format.setInteger(MediaFormat.KEY_IS_ADTS, 1)
                        format.setByteBuffer(
                            "csd-0",
                            ByteBuffer.wrap(
                                aacAudioSpecificConfig(this.sampleRate, outputChannelCount),
                            ),
                        )
                    }
                    codec.configure(format, null, null, 0)
                    codec.start()
                    codec
                }
                audioTrack = createdTrack
                decoder = createdDecoder
            } catch (error: Throwable) {
                createdDecoder?.let { codec ->
                    runCatching { codec.stop() }
                    runCatching { codec.release() }
                }
                runCatching { createdTrack.stop() }
                runCatching { createdTrack.release() }
                throw error
            }
        }

        fun write(data: ByteArray) {
            val codec = decoder
            if (codec == null) {
                writePcm(data)
                return
            }
            val inputIndex = codec.dequeueInputBuffer(AUDIO_DEQUEUE_TIMEOUT_US)
            if (inputIndex >= 0) {
                val input = requireNotNull(codec.getInputBuffer(inputIndex))
                input.clear()
                check(data.size <= input.remaining()) {
                    "ICCOA audio frame exceeds decoder input capacity"
                }
                input.put(data)
                codec.queueInputBuffer(
                    inputIndex,
                    0,
                    data.size,
                    System.nanoTime() / 1_000L,
                    0,
                )
            }
            val info = MediaCodec.BufferInfo()
            while (true) {
                val outputIndex = codec.dequeueOutputBuffer(info, 0)
                if (outputIndex < 0) return
                codec.getOutputBuffer(outputIndex)?.let { output ->
                    output.position(info.offset)
                    output.limit(info.offset + info.size)
                    val pcm = ByteArray(info.size)
                    output.get(pcm)
                    writePcm(pcm)
                }
                codec.releaseOutputBuffer(outputIndex, false)
            }
        }

        private fun writePcm(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val written = audioTrack.write(data, offset, data.size - offset)
                check(written > 0) { "ICCOA audio output write failed: $written" }
                offset += written
            }
        }

        override fun close() {
            decoder?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            runCatching { audioTrack.stop() }
            runCatching { audioTrack.release() }
        }
    }

    companion object {
        private const val TAG = "android-link"
        private const val MAX_VIDEO_QUEUE_SIZE = 120
        private const val MAX_AUDIO_QUEUE_SIZE = 256
        private const val VIDEO_DEQUEUE_TIMEOUT_US = 10_000L
        private const val AUDIO_DEQUEUE_TIMEOUT_US = 10_000L
        private val AAC_SAMPLE_RATES = intArrayOf(
            96_000,
            88_200,
            64_000,
            48_000,
            44_100,
            32_000,
            24_000,
            22_050,
            16_000,
            12_000,
            11_025,
            8_000,
            7_350,
        )

        internal fun containsH264Idr(data: ByteArray): Boolean {
            var index = 0
            while (index + 3 < data.size) {
                val startCodeSize = when {
                    data[index] == 0.toByte() &&
                        data[index + 1] == 0.toByte() &&
                        data[index + 2] == 1.toByte() -> 3
                    index + 4 < data.size &&
                        data[index] == 0.toByte() &&
                        data[index + 1] == 0.toByte() &&
                        data[index + 2] == 0.toByte() &&
                        data[index + 3] == 1.toByte() -> 4
                    else -> {
                        index++
                        continue
                    }
                }
                val nalOffset = index + startCodeSize
                if (nalOffset < data.size && data[nalOffset].toInt() and 0x1f == 5) return true
                index = nalOffset + 1
            }
            return false
        }

        internal fun aacAudioSpecificConfig(sampleRate: Int, channelCount: Int): ByteArray {
            val frequencyIndex = AAC_SAMPLE_RATES.indexOf(sampleRate)
            require(frequencyIndex >= 0) { "Unsupported AAC sample rate $sampleRate" }
            require(channelCount in 1..7) { "Unsupported AAC channel count $channelCount" }
            val objectType = MediaCodecInfo.CodecProfileLevel.AACObjectLC
            return byteArrayOf(
                ((objectType shl 3) or (frequencyIndex ushr 1)).toByte(),
                (((frequencyIndex and 1) shl 7) or (channelCount shl 3)).toByte(),
            )
        }
    }
}
