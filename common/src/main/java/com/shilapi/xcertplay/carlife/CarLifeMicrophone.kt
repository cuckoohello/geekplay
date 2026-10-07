package com.shilapi.xcertplay.carlife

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

internal class AndroidCarLifeMicrophone(
    context: Context,
    private val sender: CarLifeFrameSender,
) : CarLifeMicrophone {
    private val applicationContext = context.applicationContext
    private val stateLock = Any()

    @Volatile
    private var recording = false
    private var recorder: AudioRecord? = null
    private var captureThread: Thread? = null

    override fun prepare() {
        synchronized(stateLock) {
            requirePermission()
            if (recorder == null) recorder = createRecorder()
        }
    }

    override fun start() {
        synchronized(stateLock) {
            if (recording) return
            prepare()
            val activeRecorder = requireNotNull(recorder)
            activeRecorder.startRecording()
            check(activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "CarLife microphone did not enter recording state"
            }
            recording = true
            captureThread = Thread(
                { capture(activeRecorder) },
                "carlife-microphone",
            ).apply {
                isDaemon = true
                start()
            }
        }
    }

    override fun stop() {
        val activeRecorder = synchronized(stateLock) {
            if (!recording) return
            recording = false
            recorder
        }
        runCatching { activeRecorder?.stop() }
    }

    override fun close() {
        stop()
        val activeRecorder = synchronized(stateLock) {
            val owned = recorder
            recorder = null
            captureThread = null
            owned
        }
        runCatching { activeRecorder?.release() }
    }

    private fun capture(activeRecorder: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
        try {
            while (recording) {
                val read = activeRecorder.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (recording) Log.w(TAG, "AudioRecord read failed result=$read")
                    break
                }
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
            if (recording) Log.e(TAG, "CarLife microphone capture failed", error)
        } finally {
            recording = false
            runCatching {
                if (activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    activeRecorder.stop()
                }
            }
        }
    }

    private fun requirePermission() {
        if (
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.MICROPHONE_PERMISSION_REQUIRED,
                "Microphone permission is required for CarLife voice input",
            )
        }
    }

    @Suppress("MissingPermission")
    private fun createRecorder(): AudioRecord {
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimum > 0) { "CarLife microphone buffer is unavailable" }
        @Suppress("DEPRECATION")
        val next = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, RECORD_BUFFER_BYTES),
        )
        check(next.state == AudioRecord.STATE_INITIALIZED) {
            next.release()
            "CarLife microphone initialization failed"
        }
        return next
    }

    private companion object {
        const val TAG = "CarLifeMicrophone"
        const val SAMPLE_RATE = 16_000
        const val CAPTURE_CHUNK_BYTES = 1_024
        const val RECORD_BUFFER_BYTES = 64 * 1_024
    }
}
