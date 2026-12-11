package com.geekplay.protocol.carlife

import android.media.AudioTrack
import com.geekplay.media.AudioTrackMetrics
import com.geekplay.media.MediaMetricsMonitor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], shadows = [CarLifeAudioMetricsTest.PrebufferingTrack::class])
class CarLifeAudioMetricsTest {
    @Implements(AudioTrack::class)
    class PrebufferingTrack : ShadowAudioTrack() {
        // The default shadow immediately consumes writes, even before track.play().
        @Implementation
        override fun getPlaybackHeadPosition() = 0
    }

    @Test
    fun mainPcmWritesProduceRealBufferSamplesAndNavigationDoesNotPolluteThem() {
        val renderer = AndroidCarLifeAudioRenderer(RuntimeEnvironment.getApplication())
        val monitor = MediaMetricsMonitor()
        val workers = mutableListOf<Thread>()
        try {
            renderer.setMediaMetricsMonitor(monitor)
            renderer.configure(CarLifeAudioStream.MEDIA, CarLifeAudioConfig(48_000, 2, 16))
            val outputs: ConcurrentHashMap<CarLifeAudioStream, Any> = ReflectionHelpers.getField(renderer, "outputs")
            val main = requireNotNull(outputs[CarLifeAudioStream.MEDIA])
            workers += ReflectionHelpers.getField<Thread>(main, "worker")
            assertTrue(ReflectionHelpers.getField<Any>(main, "metrics") is AudioTrackMetrics)
            renderer.write(CarLifeAudioStream.MEDIA, ByteArray(480 * 4))
            val deadline = System.nanoTime() + 2_000_000_000L
            while (monitor.snapshot().audioLatencyMs == 0f && System.nanoTime() < deadline) Thread.sleep(5)
            assertEquals(10f, monitor.snapshot().audioLatencyMs, 0.001f)
            assertNull(monitor.snapshot().audioOutputLatencyMs)

            renderer.configure(CarLifeAudioStream.TTS, CarLifeAudioConfig(48_000, 2, 16))
            val navigation = requireNotNull(outputs[CarLifeAudioStream.TTS])
            workers += ReflectionHelpers.getField<Thread>(navigation, "worker")
            assertNull(ReflectionHelpers.getField<Any?>(navigation, "metrics"))
            assertNull(ReflectionHelpers.getField<Any?>(navigation, "mediaMetricsMonitor"))
            renderer.setMediaMetricsMonitor(null)
            assertNull(ReflectionHelpers.getField<Any?>(main, "mediaMetricsMonitor"))
        } finally {
            renderer.close()
            workers.forEach { it.join(1_000); assertFalse(it.isAlive) }
        }
    }

    @Test
    fun audioDiagnosticsRecordConfigurationAndPeriodicStats() {
        val lines = CopyOnWriteArrayList<String>()
        val renderer = AndroidCarLifeAudioRenderer(
            context = RuntimeEnvironment.getApplication(),
            diagnostics = lines::add,
            statsIntervalNanos = 10_000_000L,
        )
        try {
            renderer.configure(CarLifeAudioStream.MEDIA, CarLifeAudioConfig(48_000, 2, 16))
            renderer.write(CarLifeAudioStream.MEDIA, ByteArray(480 * 4))
            val deadline = System.nanoTime() + 2_000_000_000L
            while (lines.none { it.contains("stat stream=media") } &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(5)
            }
            assertTrue(lines.any {
                it.contains("cfg stream=media") &&
                    it.contains("rate=48000") &&
                    it.contains("pcm16")
            })
            assertTrue(lines.any {
                it.contains("stat stream=media") &&
                    it.contains("q=") &&
                    it.contains("play=") &&
                    it.contains("mode=")
            })
        } finally {
            renderer.close()
        }
    }
}
