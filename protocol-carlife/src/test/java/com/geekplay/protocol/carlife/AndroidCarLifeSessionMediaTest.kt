package com.geekplay.protocol.carlife

import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class AndroidCarLifeSessionMediaTest {
    @Test
    fun theSameMonitorReachesTheVideoSinkAndMainAudioRenderer() {
        val media = AndroidCarLifeSessionMedia(
            context = RuntimeEnvironment.getApplication(),
            initialVideoInfo = CarLifeVideoEncoderInfo(1280, 720, 30),
            sender = CarLifeFrameSender { true }, microphoneEnabled = false,
            mainMediaAudioBufferDurationMs = 300,
            navigationAudioOutputPlan = NavigationAudioOutputPlan(AudioManager.STREAM_MUSIC, null),
        )
        try {
            val monitor = com.geekplay.media.MediaMetricsMonitor()
            media.setMediaMetricsMonitor(monitor)
            val sink: com.geekplay.media.AndroidMediaSink = ReflectionHelpers.getField(media, "sink")
            val audio: AndroidCarLifeAudioRenderer = ReflectionHelpers.getField(media, "audioRenderer")
            assertSame(monitor, ReflectionHelpers.getField<Any>(sink, "mediaMetricsMonitor"))
            assertSame(monitor, ReflectionHelpers.getField<Any>(audio, "mediaMetricsMonitor"))
            media.setMediaMetricsMonitor(null)
            assertEquals(null, ReflectionHelpers.getField<Any?>(sink, "mediaMetricsMonitor"))
            assertEquals(null, ReflectionHelpers.getField<Any?>(audio, "mediaMetricsMonitor"))
            media.setMediaMetricsMonitor(monitor)
            media.close()
            media.setMediaMetricsMonitor(monitor)
            assertEquals(null, ReflectionHelpers.getField<Any?>(sink, "mediaMetricsMonitor"))
            assertEquals(null, ReflectionHelpers.getField<Any?>(audio, "mediaMetricsMonitor"))
        } finally { media.close() }
    }

    @Test
    fun negotiatedFrameRateReachesTheAndroidDecoderInsteadOfItsFallbackDefault() {
        for (fps in listOf(15, 30, 60)) {
            val media = AndroidCarLifeSessionMedia(
                context = RuntimeEnvironment.getApplication(),
                initialVideoInfo = CarLifeVideoEncoderInfo(1280, 720, fps),
                sender = CarLifeFrameSender { true },
                microphoneEnabled = false,
                mainMediaAudioBufferDurationMs = 300,
                navigationAudioOutputPlan = NavigationAudioOutputPlan(AudioManager.STREAM_MUSIC, null),
            )
            try {
                val sink: com.geekplay.media.AndroidMediaSink = ReflectionHelpers.getField(media, "sink")
                assertEquals(fps, ReflectionHelpers.getField<Int>(sink, "videoFrameRate"))
            } finally {
                media.close()
            }
        }
    }
}
