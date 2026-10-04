package com.shilapi.xcertplay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.shilapi.xcertplay.host.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

internal enum class MicrophoneHealthStatus {
    SIGNAL_DETECTED,
    LOW_SIGNAL,
    CLIPPING,
    PERMISSION_REQUIRED,
    SESSION_ACTIVE,
    UNAVAILABLE,
    READ_FAILED,
}

internal data class MicrophoneEffectAvailability(
    val acousticEchoCanceler: Boolean?,
    val noiseSuppressor: Boolean?,
    val automaticGainControl: Boolean?,
)

internal data class MicrophoneSampleRateCheck(
    val sampleRate: Int,
    val minBufferBytes: Int?,
    val failure: String? = null,
)

internal data class MicrophoneCaptureConfiguration(
    val source: Int,
    val sampleRate: Int,
)

internal data class MicrophoneSignalMetrics(
    val sampleCount: Int,
    val durationMillis: Long,
    val rmsDbfs: Double?,
    val peakPercent: Double,
    val clippingPercent: Double,
)

internal data class MicrophoneProbeAttempt(
    val configuration: MicrophoneCaptureConfiguration,
    val failure: String,
)

internal data class MicrophoneHealthSnapshot(
    val collectedAt: String,
    val status: MicrophoneHealthStatus,
    val permissionGranted: Boolean,
    val sampleRates: List<MicrophoneSampleRateCheck>,
    val selectedConfiguration: MicrophoneCaptureConfiguration?,
    val metrics: MicrophoneSignalMetrics?,
    val effects: MicrophoneEffectAvailability,
    val attempts: List<MicrophoneProbeAttempt> = emptyList(),
) {
    fun rows(context: Context): List<HeadUnitInfoRow> = buildList {
        add(HeadUnitInfoRow(R.string.microphone_health_result, context.getString(status.text)))
        add(
            HeadUnitInfoRow(
                R.string.microphone_health_permission,
                context.getString(
                    if (permissionGranted) {
                        R.string.microphone_health_permission_granted
                    } else {
                        R.string.microphone_health_permission_required
                    },
                ),
            ),
        )
        add(
            HeadUnitInfoRow(
                R.string.microphone_health_sample_rates,
                sampleRates.joinToString(", ") { check ->
                    when {
                        check.minBufferBytes != null ->
                            "${check.sampleRate} Hz (${check.minBufferBytes} B)"
                        check.failure != null -> "${check.sampleRate} Hz (${check.failure})"
                        else -> "${check.sampleRate} Hz (-)"
                    }
                }.ifBlank { context.getString(R.string.head_info_unknown) },
            ),
        )
        val selected = selectedConfiguration
        add(
            HeadUnitInfoRow(
                R.string.microphone_health_capture_path,
                if (selected != null) {
                    "${microphoneSourceName(selected.source)} (${selected.source}) · " +
                        "${selected.sampleRate} Hz · PCM 16-bit mono"
                } else {
                    attempts.lastOrNull()?.let { attempt ->
                        "${microphoneSourceName(attempt.configuration.source)} " +
                            "(${attempt.configuration.source}) · " +
                            "${attempt.configuration.sampleRate} Hz · ${attempt.failure}"
                    } ?: context.getString(R.string.microphone_health_no_capture_path)
                },
            ),
        )
        metrics?.let { signal ->
            val rms = signal.rmsDbfs?.let { "%.1f dBFS".format(Locale.ROOT, it) }
                ?: context.getString(R.string.microphone_health_below_measurement)
            add(
                HeadUnitInfoRow(
                    R.string.microphone_health_signal_level,
                    context.getString(
                        R.string.microphone_health_signal_value,
                        rms,
                        signal.peakPercent,
                        signal.durationMillis,
                    ),
                ),
            )
            add(
                HeadUnitInfoRow(
                    R.string.microphone_health_clipping,
                    context.getString(
                        R.string.microphone_health_clipping_value,
                        signal.clippingPercent,
                    ),
                ),
            )
        }
        add(
            HeadUnitInfoRow(
                R.string.microphone_health_effects,
                listOf(
                    "AEC=${effectLabel(context, effects.acousticEchoCanceler)}",
                    "NS=${effectLabel(context, effects.noiseSuppressor)}",
                    "AGC=${effectLabel(context, effects.automaticGainControl)}",
                ).joinToString(" · "),
            ),
        )
    }

    fun report(context: Context): String = buildString {
        appendLine("Microphone health check · $collectedAt")
        appendLine(context.getString(R.string.microphone_health_limits))
        rows(context).forEach { row ->
            appendLine("${context.getString(row.label)}: ${row.value}")
        }
    }

    private fun effectLabel(context: Context, available: Boolean?): String = context.getString(
        when (available) {
            true -> R.string.microphone_health_effect_available
            false -> R.string.microphone_health_effect_unavailable
            null -> R.string.microphone_health_effect_unknown
        },
    )
}

private val MicrophoneHealthStatus.text: Int
    get() = when (this) {
        MicrophoneHealthStatus.SIGNAL_DETECTED -> R.string.microphone_health_signal_detected
        MicrophoneHealthStatus.LOW_SIGNAL -> R.string.microphone_health_low_signal
        MicrophoneHealthStatus.CLIPPING -> R.string.microphone_health_clipping_detected
        MicrophoneHealthStatus.PERMISSION_REQUIRED ->
            R.string.microphone_health_permission_required_result
        MicrophoneHealthStatus.SESSION_ACTIVE -> R.string.microphone_health_session_active
        MicrophoneHealthStatus.UNAVAILABLE -> R.string.microphone_health_unavailable
        MicrophoneHealthStatus.READ_FAILED -> R.string.microphone_health_read_failed
    }

internal interface MicrophoneProbeRecorder {
    val initialized: Boolean
    val recording: Boolean
    fun start()
    fun read(samples: ShortArray): Int
    fun stop()
    fun release()
}

internal interface MicrophoneProbeBackend {
    fun minimumBufferBytes(sampleRate: Int): Int
    fun open(source: Int, sampleRate: Int, bufferBytes: Int): MicrophoneProbeRecorder
    fun effects(): MicrophoneEffectAvailability
}

private class AndroidMicrophoneProbeBackend : MicrophoneProbeBackend {
    override fun minimumBufferBytes(sampleRate: Int): Int = AudioRecord.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
    )

    @SuppressLint("MissingPermission")
    override fun open(
        source: Int,
        sampleRate: Int,
        bufferBytes: Int,
    ): MicrophoneProbeRecorder {
        @Suppress("DEPRECATION")
        val audioRecord = AudioRecord(
            source,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes,
        )
        return object : MicrophoneProbeRecorder {
            override val initialized: Boolean
                get() = audioRecord.state == AudioRecord.STATE_INITIALIZED
            override val recording: Boolean
                get() = audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING

            override fun start() = audioRecord.startRecording()
            override fun read(samples: ShortArray): Int =
                audioRecord.read(samples, 0, samples.size)
            override fun stop() = audioRecord.stop()
            override fun release() = audioRecord.release()
        }
    }

    override fun effects() = MicrophoneEffectAvailability(
        acousticEchoCanceler = available { AcousticEchoCanceler.isAvailable() },
        noiseSuppressor = available { NoiseSuppressor.isAvailable() },
        automaticGainControl = available { AutomaticGainControl.isAvailable() },
    )

    private fun available(read: () -> Boolean): Boolean? = try {
        read()
    } catch (_: Exception) {
        null
    }
}

internal class MicrophoneHealthProbe(
    context: Context,
    private val backend: MicrophoneProbeBackend = AndroidMicrophoneProbeBackend(),
    private val now: () -> Date = { Date() },
) {
    private val appContext = context.applicationContext ?: context

    fun run(captureAllowed: () -> Boolean): MicrophoneHealthSnapshot {
        val effects = runCatching { backend.effects() }.getOrElse {
            MicrophoneEffectAvailability(null, null, null)
        }
        if (!hasPermission()) {
            return snapshot(
                status = MicrophoneHealthStatus.PERMISSION_REQUIRED,
                permissionGranted = false,
                effects = effects,
            )
        }
        if (!captureAllowed()) {
            return snapshot(
                status = MicrophoneHealthStatus.SESSION_ACTIVE,
                permissionGranted = true,
                effects = effects,
            )
        }

        val sampleRates = CANDIDATE_SAMPLE_RATES.map { sampleRate ->
            try {
                val bytes = backend.minimumBufferBytes(sampleRate)
                MicrophoneSampleRateCheck(sampleRate, bytes.takeIf { it > 0 })
            } catch (failure: Exception) {
                MicrophoneSampleRateCheck(sampleRate, null, failure.javaClass.simpleName)
            }
        }
        val attempts = mutableListOf<MicrophoneProbeAttempt>()
        var reachedRead = false
        sampleRates.filter { it.minBufferBytes != null }.forEach { rateCheck ->
            CANDIDATE_SOURCES.forEach { source ->
                if (!captureAllowed()) {
                    return snapshot(
                        status = MicrophoneHealthStatus.SESSION_ACTIVE,
                        permissionGranted = true,
                        effects = effects,
                        sampleRates = sampleRates,
                        attempts = attempts,
                    )
                }
                val configuration = MicrophoneCaptureConfiguration(source, rateCheck.sampleRate)
                val bufferBytes = maxOf(
                    requireNotNull(rateCheck.minBufferBytes) * 2,
                    rateCheck.sampleRate * BYTES_PER_SAMPLE / 5,
                )
                val recorder = try {
                    backend.open(source, rateCheck.sampleRate, bufferBytes)
                } catch (failure: Exception) {
                    attempts += MicrophoneProbeAttempt(
                        configuration,
                        "create/${failure.javaClass.simpleName}",
                    )
                    return@forEach
                }
                var started = false
                try {
                    if (!recorder.initialized) {
                        attempts += MicrophoneProbeAttempt(configuration, "initialize")
                        return@forEach
                    }
                    try {
                        recorder.start()
                        started = recorder.recording
                    } catch (failure: Exception) {
                        attempts += MicrophoneProbeAttempt(
                            configuration,
                            "start/${failure.javaClass.simpleName}",
                        )
                        return@forEach
                    }
                    if (!started) {
                        attempts += MicrophoneProbeAttempt(configuration, "start/state")
                        return@forEach
                    }
                    reachedRead = true
                    when (
                        val capture = capture(
                            recorder = recorder,
                            sampleRate = rateCheck.sampleRate,
                            captureAllowed = captureAllowed,
                        )
                    ) {
                        CaptureOutcome.SessionActive -> {
                            return snapshot(
                                status = MicrophoneHealthStatus.SESSION_ACTIVE,
                                permissionGranted = true,
                                effects = effects,
                                sampleRates = sampleRates,
                                attempts = attempts,
                            )
                        }
                        is CaptureOutcome.Failure -> {
                            attempts += MicrophoneProbeAttempt(configuration, capture.reason)
                        }
                        is CaptureOutcome.Success -> {
                            return snapshot(
                                status = classifyMicrophoneSignal(capture.metrics),
                                permissionGranted = true,
                                effects = effects,
                                sampleRates = sampleRates,
                                selectedConfiguration = configuration,
                                metrics = capture.metrics,
                                attempts = attempts,
                            )
                        }
                    }
                } finally {
                    if (started) runCatching { recorder.stop() }
                    runCatching { recorder.release() }
                }
            }
        }
        return snapshot(
            status = if (reachedRead) {
                MicrophoneHealthStatus.READ_FAILED
            } else {
                MicrophoneHealthStatus.UNAVAILABLE
            },
            permissionGranted = true,
            effects = effects,
            sampleRates = sampleRates,
            attempts = attempts,
        )
    }

    private fun capture(
        recorder: MicrophoneProbeRecorder,
        sampleRate: Int,
        captureAllowed: () -> Boolean,
    ): CaptureOutcome {
        val targetSamples = sampleRate * TARGET_CAPTURE_MILLIS / 1_000
        val minimumSamples = sampleRate * MINIMUM_CAPTURE_MILLIS / 1_000
        val buffer = ShortArray((sampleRate / 20).coerceAtLeast(256))
        val accumulator = MicrophoneSignalAccumulator()
        var emptyReads = 0
        while (accumulator.sampleCount < targetSamples && emptyReads < MAX_EMPTY_READS) {
            if (!captureAllowed()) return CaptureOutcome.SessionActive
            val count = try {
                recorder.read(buffer)
            } catch (failure: Exception) {
                return CaptureOutcome.Failure("read/${failure.javaClass.simpleName}")
            }
            when {
                count < 0 -> return CaptureOutcome.Failure("read/$count")
                count == 0 -> emptyReads += 1
                else -> {
                    accumulator.add(buffer, count)
                    emptyReads = 0
                }
            }
        }
        return if (accumulator.sampleCount >= minimumSamples) {
            CaptureOutcome.Success(accumulator.metrics(sampleRate))
        } else {
            CaptureOutcome.Failure("read/no-data")
        }
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun snapshot(
        status: MicrophoneHealthStatus,
        permissionGranted: Boolean,
        effects: MicrophoneEffectAvailability,
        sampleRates: List<MicrophoneSampleRateCheck> = emptyList(),
        selectedConfiguration: MicrophoneCaptureConfiguration? = null,
        metrics: MicrophoneSignalMetrics? = null,
        attempts: List<MicrophoneProbeAttempt> = emptyList(),
    ) = MicrophoneHealthSnapshot(
        collectedAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(now()),
        status = status,
        permissionGranted = permissionGranted,
        sampleRates = sampleRates,
        selectedConfiguration = selectedConfiguration,
        metrics = metrics,
        effects = effects,
        attempts = attempts.toList(),
    )

    private sealed interface CaptureOutcome {
        data class Success(val metrics: MicrophoneSignalMetrics) : CaptureOutcome
        data class Failure(val reason: String) : CaptureOutcome
        data object SessionActive : CaptureOutcome
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val TARGET_CAPTURE_MILLIS = 750
        const val MINIMUM_CAPTURE_MILLIS = 200
        const val MAX_EMPTY_READS = 8
        val CANDIDATE_SAMPLE_RATES = listOf(16_000, 24_000, 48_000, 44_100)
        val CANDIDATE_SOURCES = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
    }
}

internal class MicrophoneSignalAccumulator {
    var sampleCount: Int = 0
        private set
    private var squareSum = 0.0
    private var peak = 0
    private var clippingSamples = 0

    fun add(samples: ShortArray, count: Int) {
        require(count in 0..samples.size)
        for (index in 0 until count) {
            val value = samples[index].toInt()
            val magnitude = if (value == Short.MIN_VALUE.toInt()) 32_768 else abs(value)
            squareSum += value.toDouble() * value
            peak = maxOf(peak, magnitude)
            if (magnitude >= CLIPPING_MAGNITUDE) clippingSamples += 1
        }
        sampleCount += count
    }

    fun metrics(sampleRate: Int): MicrophoneSignalMetrics {
        require(sampleRate > 0)
        val rms = if (sampleCount == 0) 0.0 else sqrt(squareSum / sampleCount)
        return MicrophoneSignalMetrics(
            sampleCount = sampleCount,
            durationMillis = sampleCount.toLong() * 1_000 / sampleRate,
            rmsDbfs = rms.takeIf { it > 0.0 }?.let { 20.0 * log10(it / 32_768.0) },
            peakPercent = peak * 100.0 / 32_768.0,
            clippingPercent = if (sampleCount == 0) {
                0.0
            } else {
                clippingSamples * 100.0 / sampleCount
            },
        )
    }

    private companion object {
        const val CLIPPING_MAGNITUDE = 32_700
    }
}

internal fun classifyMicrophoneSignal(metrics: MicrophoneSignalMetrics): MicrophoneHealthStatus =
    when {
        metrics.clippingPercent >= 0.5 -> MicrophoneHealthStatus.CLIPPING
        metrics.rmsDbfs == null ||
            metrics.rmsDbfs < -50.0 ||
            metrics.peakPercent < 2.0 -> MicrophoneHealthStatus.LOW_SIGNAL
        else -> MicrophoneHealthStatus.SIGNAL_DETECTED
    }

private fun microphoneSourceName(source: Int): String = when (source) {
    MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
    MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
    MediaRecorder.AudioSource.MIC -> "MIC"
    else -> "SOURCE_$source"
}
