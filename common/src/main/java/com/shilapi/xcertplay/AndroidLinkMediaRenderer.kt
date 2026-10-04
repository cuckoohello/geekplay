package com.shilapi.xcertplay

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import com.shilapi.xcertplay.androidlink.AndroidLinkProjectionListener
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidLinkMediaRenderer(
    private val onFirstFrameRendered: () -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : AndroidLinkProjectionListener, Closeable {
    private val closed = AtomicBoolean(false)
    private val videoQueue = LinkedBlockingDeque<ByteArray>(MAX_VIDEO_QUEUE_SIZE)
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
    @Volatile private var audioRenderer: AudioRenderer? = null
    private var firstFrameRendered = false

    init {
        videoWorker.execute(::videoLoop)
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
            videoFormat = VideoFormat(mimeType, width, height)
            releaseVideoCodec()
            configureVideoCodec()
        }
    }

    override fun onVideoData(data: ByteArray) {
        if (closed.get() || data.isEmpty()) return
        if (!videoQueue.offerLast(data)) {
            videoQueue.clear()
            videoQueue.offerLast(data)
        }
    }

    override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) {
        audioWorker.execute {
            synchronized(audioLock) {
                audioRenderer?.close()
                audioRenderer = AudioRenderer(mimeType, sampleRate, channelCount)
            }
        }
    }

    override fun onAudioData(audioType: Int, data: ByteArray) {
        if (closed.get() || data.isEmpty()) return
        audioWorker.execute {
            synchronized(audioLock) {
                audioRenderer?.write(data)
            }
        }
    }

    override fun onProjectionStopped() = Unit

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        videoWorker.shutdownNow()
        audioWorker.shutdownNow()
        videoQueue.clear()
        synchronized(videoLock) {
            releaseVideoCodec()
            surface = null
        }
        synchronized(audioLock) {
            audioRenderer?.close()
            audioRenderer = null
        }
    }

    private fun videoLoop() {
        try {
            while (!closed.get()) {
                val frame = videoQueue.takeFirst()
                val codec = synchronized(videoLock) {
                    videoCodec ?: configureVideoCodec()
                } ?: continue
                val inputIndex = codec.dequeueInputBuffer(VIDEO_DEQUEUE_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val input = codec.getInputBuffer(inputIndex) ?: continue
                    input.clear()
                    if (frame.size > input.remaining()) {
                        throw IllegalStateException(
                            "ICCOA video access unit exceeds decoder input capacity",
                        )
                    }
                    input.put(frame)
                    codec.queueInputBuffer(
                        inputIndex,
                        0,
                        frame.size,
                        System.nanoTime() / 1_000L,
                        0,
                    )
                }
                drainVideo(codec)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Throwable) {
            if (!closed.get()) onFailure(error)
        }
    }

    private fun configureVideoCodec(): MediaCodec? {
        if (closed.get()) return null
        videoCodec?.let { return it }
        val output = surface ?: return null
        val format = videoFormat ?: return null
        return try {
            MediaCodec.createDecoderByType(format.mimeType).also { codec ->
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
                videoCodec = codec
            }
        } catch (error: Throwable) {
            onFailure(error)
            null
        }
    }

    private fun drainVideo(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!closed.get()) {
            val index = codec.dequeueOutputBuffer(info, 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    Log.i(TAG, "ICCOA video output ${codec.outputFormat}")
                index >= 0 -> {
                    codec.releaseOutputBuffer(index, true)
                    if (!firstFrameRendered) {
                        firstFrameRendered = true
                        onFirstFrameRendered()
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

    private class AudioRenderer(
        private val mimeType: String,
        sampleRate: Int,
        channelCount: Int,
    ) : Closeable {
        private val sampleRate = sampleRate.coerceAtLeast(8_000)
        private val channelMask =
            if (channelCount <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        private val audioTrack: AudioTrack
        private val decoder: MediaCodec?

        init {
            val minimumBuffer = AudioTrack.getMinBufferSize(
                this.sampleRate,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(this.sampleRate / 5)
            audioTrack = AudioTrack(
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
            ).also { it.play() }
            decoder = if (mimeType.equals(MediaFormat.MIMETYPE_AUDIO_RAW, true)) {
                null
            } else {
                MediaCodec.createDecoderByType(mimeType).also { codec ->
                    val format = MediaFormat.createAudioFormat(
                        mimeType,
                        this.sampleRate,
                        if (channelCount <= 1) 1 else 2,
                    )
                    if (mimeType.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true)) {
                        format.setInteger(
                            MediaFormat.KEY_AAC_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AACObjectLC,
                        )
                        format.setInteger(MediaFormat.KEY_IS_ADTS, 1)
                        format.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0x11, 0x90.toByte())))
                    }
                    codec.configure(format, null, null, 0)
                    codec.start()
                }
            }
        }

        fun write(data: ByteArray) {
            val codec = decoder
            if (codec == null) {
                audioTrack.write(data, 0, data.size)
                return
            }
            val inputIndex = codec.dequeueInputBuffer(AUDIO_DEQUEUE_TIMEOUT_US)
            if (inputIndex >= 0) {
                codec.getInputBuffer(inputIndex)?.let { input ->
                    input.clear()
                    if (data.size <= input.remaining()) {
                        input.put(data)
                        codec.queueInputBuffer(
                            inputIndex,
                            0,
                            data.size,
                            System.nanoTime() / 1_000L,
                            0,
                        )
                    }
                }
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
                    audioTrack.write(pcm, 0, pcm.size)
                }
                codec.releaseOutputBuffer(outputIndex, false)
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
        private const val VIDEO_DEQUEUE_TIMEOUT_US = 10_000L
        private const val AUDIO_DEQUEUE_TIMEOUT_US = 10_000L
    }
}
