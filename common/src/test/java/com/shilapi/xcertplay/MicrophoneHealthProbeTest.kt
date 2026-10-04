package com.shilapi.xcertplay

import android.Manifest
import android.media.AudioRecord
import android.media.MediaRecorder
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MicrophoneHealthProbeTest {
    private val application = RuntimeEnvironment.getApplication()
    private val context by lazy { AppLanguage.ENGLISH.wrap(application) }

    @Before
    fun grantMicrophonePermission() {
        shadowOf(application).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @Test
    fun returnsPermissionResultWithoutOpeningAudioRecord() {
        shadowOf(application).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val backend = FakeBackend()

        val snapshot = probe(backend).run { true }

        assertEquals(MicrophoneHealthStatus.PERMISSION_REQUIRED, snapshot.status)
        assertFalse(snapshot.permissionGranted)
        assertTrue(snapshot.sampleRates.isEmpty())
        assertTrue(backend.opened.isEmpty())
    }

    @Test
    fun refusesToProbeWhileCarPlayOwnsTheSession() {
        val backend = FakeBackend()

        val snapshot = probe(backend).run { false }

        assertEquals(MicrophoneHealthStatus.SESSION_ACTIVE, snapshot.status)
        assertTrue(snapshot.permissionGranted)
        assertTrue(snapshot.sampleRates.isEmpty())
        assertTrue(backend.opened.isEmpty())
    }

    @Test
    fun fallsBackToTheNextSourceAndReportsSignalMetrics() {
        val backend = FakeBackend(
            recorder = { source, _ ->
                FakeRecorder(
                    initialized = source != MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleValue = 2_000,
                )
            },
        )

        val snapshot = probe(backend).run { true }

        assertEquals(MicrophoneHealthStatus.SIGNAL_DETECTED, snapshot.status)
        assertEquals(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            snapshot.selectedConfiguration?.source,
        )
        assertEquals(16_000, snapshot.selectedConfiguration?.sampleRate)
        assertEquals(1, snapshot.attempts.size)
        assertEquals("initialize", snapshot.attempts.single().failure)
        assertTrue(requireNotNull(snapshot.metrics).sampleCount >= 12_000)
        assertTrue(requireNotNull(snapshot.metrics).rmsDbfs!! > -30.0)
        assertTrue(backend.recorders.all { it.released })
        assertEquals(
            listOf(16_000, 24_000, 48_000, 44_100),
            snapshot.sampleRates.map { it.sampleRate },
        )
        assertEquals(listOf(16_000), snapshot.sampleRates.filter {
            it.minBufferBytes != null
        }.map { it.sampleRate })
    }

    @Test
    fun distinguishesLowSignalAndClippingWithoutKeepingSamples() {
        val silent = MicrophoneSignalAccumulator().apply {
            add(ShortArray(16_000), 16_000)
        }.metrics(16_000)
        val clipped = MicrophoneSignalAccumulator().apply {
            add(ShortArray(1_000) { Short.MAX_VALUE }, 1_000)
        }.metrics(16_000)

        assertEquals(MicrophoneHealthStatus.LOW_SIGNAL, classifyMicrophoneSignal(silent))
        assertNull(silent.rmsDbfs)
        assertEquals(MicrophoneHealthStatus.CLIPPING, classifyMicrophoneSignal(clipped))
        assertEquals(100.0, clipped.clippingPercent, 0.001)
    }

    @Test
    fun reportsReadFailureAfterTryingEverySource() {
        val backend = FakeBackend(
            recorder = { _, _ -> FakeRecorder(readResult = AudioRecord.ERROR_INVALID_OPERATION) },
        )

        val snapshot = probe(backend).run { true }

        assertEquals(MicrophoneHealthStatus.READ_FAILED, snapshot.status)
        assertNull(snapshot.selectedConfiguration)
        assertEquals(3, snapshot.attempts.size)
        assertTrue(snapshot.attempts.all { it.failure == "read/${AudioRecord.ERROR_INVALID_OPERATION}" })
        assertTrue(backend.recorders.all { it.released })
    }

    @Test
    fun formatsAReviewableReportWithoutAudioContent() {
        val backend = FakeBackend(
            effects = MicrophoneEffectAvailability(true, false, null),
        )
        val snapshot = probe(backend).run { true }

        val report = snapshot.report(context)

        assertTrue(report.contains(snapshot.collectedAt))
        assertTrue(report.contains(context.getString(R.string.microphone_health_result)))
        assertTrue(report.contains("AEC=available"))
        assertTrue(report.contains("NS=unavailable"))
        assertTrue(report.contains("AGC=unknown"))
        assertFalse(report.contains("2000, 2000"))
    }

    private fun probe(backend: FakeBackend) = MicrophoneHealthProbe(
        context = context,
        backend = backend,
        now = { Date(1_700_000_000_000L) },
    )

    private class FakeBackend(
        private val recorder: (source: Int, sampleRate: Int) -> FakeRecorder = { _, _ ->
            FakeRecorder(sampleValue = 2_000)
        },
        private val effects: MicrophoneEffectAvailability =
            MicrophoneEffectAvailability(true, true, false),
    ) : MicrophoneProbeBackend {
        val opened = mutableListOf<MicrophoneCaptureConfiguration>()
        val recorders = mutableListOf<FakeRecorder>()

        override fun minimumBufferBytes(sampleRate: Int): Int =
            if (sampleRate == 16_000) 640 else AudioRecord.ERROR_BAD_VALUE

        override fun open(
            source: Int,
            sampleRate: Int,
            bufferBytes: Int,
        ): MicrophoneProbeRecorder {
            assertTrue(bufferBytes >= 1_280)
            opened += MicrophoneCaptureConfiguration(source, sampleRate)
            return recorder(source, sampleRate).also { recorders += it }
        }

        override fun effects(): MicrophoneEffectAvailability = effects
    }

    private class FakeRecorder(
        override val initialized: Boolean = true,
        private val sampleValue: Short = 0,
        private val readResult: Int? = null,
    ) : MicrophoneProbeRecorder {
        override var recording = false
            private set
        var released = false
            private set

        override fun start() {
            recording = true
        }

        override fun read(samples: ShortArray): Int {
            readResult?.let { return it }
            samples.fill(sampleValue)
            return samples.size
        }

        override fun stop() {
            recording = false
        }

        override fun release() {
            released = true
        }
    }
}
