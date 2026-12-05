package com.geekplay.protocol.carlife

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal interface CarLifeMicrophone : Closeable {
    fun prepare()
    fun start()
    fun stop()
}

internal object NoOpCarLifeMicrophone : CarLifeMicrophone {
    override fun prepare() = Unit
    override fun start() = Unit
    override fun stop() = Unit
    override fun close() = Unit
}

internal fun carLifeMicrophoneFrame(pcm: ByteArray, timestamp: Int): CarLifeFrame =
    CarLifeFrame(
        channel = CarLifeChannel.VOICE_RECOGNITION,
        serviceType = CarLifeService.VR_MIC_DATA,
        payload = pcm,
        timestamp = timestamp,
    )

internal interface CarLifeAudioRecorder {
    val recording: Boolean
    fun start()
    fun read(buffer: ByteArray): Int
    fun stop()
    fun release()
}

internal fun interface CarLifeAudioRecorderFactory {
    fun create(): CarLifeAudioRecorder
}

internal class CarLifeMicrophoneGeneration {
    private val next = AtomicLong(0)
    private val active = AtomicLong(0)

    val isRunning: Boolean
        get() = active.get() != STOPPED

    fun begin(): Long {
        var generation = next.incrementAndGet()
        if (generation == STOPPED) generation = next.incrementAndGet()
        active.set(generation)
        return generation
    }

    fun stop() {
        active.set(STOPPED)
    }

    fun isActive(generation: Long): Boolean = active.get() == generation

    fun finish(generation: Long): Boolean = active.compareAndSet(generation, STOPPED)

    private companion object {
        const val STOPPED = 0L
    }
}

internal class AndroidCarLifeMicrophone(
    context: Context,
    private val sender: CarLifeFrameSender,
    private val recorderFactory: CarLifeAudioRecorderFactory =
        AndroidCarLifeAudioRecorderFactory,
    private val permissionChecker: (Context) -> Boolean = { candidate ->
        ContextCompat.checkSelfPermission(candidate, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    },
    private val captureJoinMillis: Long = CAPTURE_JOIN_MILLIS,
    private val microphoneGainPercent: Int = com.geekplay.media.MicrophoneGain.DEFAULT_PERCENT,
) : CarLifeMicrophone {
    private val applicationContext = context.applicationContext
    private val stateLock = Any()
    private val generation = CarLifeMicrophoneGeneration()
    val isCapturing: Boolean get() = generation.isRunning
    private val captureThread = AtomicReference<Thread?>()
    private var recorder: CarLifeAudioRecorder? = null
    private var closed = false

    override fun prepare() {
        synchronized(stateLock) {
            prepareLocked()
        }
    }

    override fun start() {
        synchronized(stateLock) {
            check(!closed) { "CarLife microphone is closed" }
            if (generation.isRunning) return
            prepareLocked()
            val activeRecorder = requireNotNull(recorder)
            activeRecorder.start()
            check(activeRecorder.recording) {
                "CarLife microphone did not enter recording state"
            }
            val activeGeneration = generation.begin()
            val worker = Thread(
                { capture(activeRecorder, activeGeneration) },
                "carlife-microphone",
            ).apply {
                isDaemon = true
            }
            captureThread.set(worker)
            try {
                worker.start()
            } catch (error: Throwable) {
                generation.finish(activeGeneration)
                captureThread.compareAndSet(worker, null)
                runCatching { activeRecorder.stop() }
                throw error
            }
        }
    }

    override fun stop() {
        synchronized(stateLock) {
            stopLocked()
        }
    }

    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
            stopLocked()
            val activeRecorder = recorder
            recorder = null
            runCatching { activeRecorder?.release() }
        }
    }

    private fun stopLocked() {
        generation.stop()
        val activeRecorder = recorder
        val worker = captureThread.get()
        runCatching { activeRecorder?.stop() }
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(captureJoinMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        captureThread.compareAndSet(worker, null)
        if (worker?.isAlive == true) {
            Log.w(TAG, "Microphone capture thread did not stop within ${captureJoinMillis}ms")
            if (recorder === activeRecorder) recorder = null
            runCatching { activeRecorder?.release() }
            worker.interrupt()
        }
    }

    private fun capture(activeRecorder: CarLifeAudioRecorder, activeGeneration: Long) {
        val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            while (generation.isActive(activeGeneration)) {
                val read = activeRecorder.read(buffer)
                if (read <= 0) {
                    if (generation.isActive(activeGeneration)) {
                        Log.w(TAG, "AudioRecord read failed result=$read")
                    }
                    break
                }
                if (!generation.isActive(activeGeneration)) break
                com.geekplay.media.MicrophoneGain.applyPcm16InPlace(buffer, read, microphoneGainPercent)
                val sent = sender.send(
                    carLifeMicrophoneFrame(
                        pcm = buffer.copyOf(read),
                        timestamp = (System.currentTimeMillis() and 0xffff_ffffL).toInt(),
                    ),
                )
                if (!sent) {
                    Log.w(TAG, "VR channel unavailable; stopping microphone")
                    break
                }
            }
        } catch (error: Throwable) {
            if (generation.isActive(activeGeneration)) {
                Log.e(TAG, "CarLife microphone capture failed", error)
            }
        } finally {
            if (generation.isActive(activeGeneration)) {
                runCatching {
                    if (activeRecorder.recording) activeRecorder.stop()
                }
                generation.finish(activeGeneration)
            }
            captureThread.compareAndSet(Thread.currentThread(), null)
        }
    }

    private fun prepareLocked() {
        check(!closed) { "CarLife microphone is closed" }
        requirePermission()
        if (recorder == null) recorder = recorderFactory.create()
    }

    private fun requirePermission() {
        if (!permissionChecker(applicationContext)) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.MICROPHONE_PERMISSION_REQUIRED,
                "Microphone permission is required for CarLife voice input",
            )
        }
    }

    private companion object {
        const val TAG = "CarLifeMicrophone"
        const val CAPTURE_CHUNK_BYTES = 1_024
        const val CAPTURE_JOIN_MILLIS = 1_000L
    }
}

private object AndroidCarLifeAudioRecorderFactory : CarLifeAudioRecorderFactory {
    @Suppress("MissingPermission")
    override fun create(): CarLifeAudioRecorder {
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimum > 0) { "CarLife microphone buffer is unavailable" }
        @Suppress("DEPRECATION")
        val next = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, RECORD_BUFFER_BYTES),
        )
        check(next.state == AudioRecord.STATE_INITIALIZED) {
            next.release()
            "CarLife microphone initialization failed"
        }
        return AndroidCarLifeAudioRecorder(next)
    }

    private const val SAMPLE_RATE = 16_000
    private const val RECORD_BUFFER_BYTES = 64 * 1_024
}

private class AndroidCarLifeAudioRecorder(
    private val delegate: AudioRecord,
) : CarLifeAudioRecorder {
    override val recording: Boolean
        get() = delegate.recordingState == AudioRecord.RECORDSTATE_RECORDING

    override fun start() {
        delegate.startRecording()
    }

    override fun read(buffer: ByteArray): Int = delegate.read(buffer, 0, buffer.size)

    override fun stop() {
        delegate.stop()
    }

    override fun release() {
        delegate.release()
    }
}
