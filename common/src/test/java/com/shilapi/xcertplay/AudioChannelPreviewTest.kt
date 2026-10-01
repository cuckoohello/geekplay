package com.shilapi.xcertplay

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AudioChannelPreviewTest {
    @Test fun cancellingAutomaticAndLegacyPreviewsReleasesTrackAndFocus() {
        val context = RuntimeEnvironment.getApplication()
        val manager = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        for (channel in listOf(0, 1)) {
            val written = CountDownLatch(1)
            val output = AtomicReference<AudioTrack>()
            val samples = AtomicReference<ByteArray>()
            val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, bytes, _ ->
                output.set(track)
                samples.set(bytes)
                written.countDown()
                CountDownLatch(1).await(2, TimeUnit.SECONDS)
            }
            ShadowAudioTrack.addAudioDataListener(listener)
            val preview = AudioChannelPreview(context) { fail("Output $it is available") }
            try {
                preview.play(channel, true)
                assertTrue("PCM reached the selected output", written.await(2, TimeUnit.SECONDS))
                val track = output.get()
                if (channel == 0) assertEquals(AudioAttributes.USAGE_MEDIA, track.audioAttributes.usage)
                else assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, track.audioAttributes.usage)
                assertTrue(samples.get().any { it.toInt() != 0 })
                assertNotNull(manager.lastAudioFocusRequest)
                val focusListener = manager.lastAudioFocusRequest.listener
                preview.close()
                await { track.state == AudioTrack.STATE_UNINITIALIZED &&
                    manager.lastAbandonedAudioFocusListener === focusListener }
                assertEquals(AudioTrack.STATE_UNINITIALIZED, track.state)
            } finally {
                preview.close()
                ShadowAudioTrack.removeAudioDataListener(listener)
            }
        }
    }

    @Test fun rejectedFocusReportsUnavailableAndIsAbandoned() {
        val context = RuntimeEnvironment.getApplication()
        val manager = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        manager.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val unavailable = mutableListOf<Int>()
        val preview = AudioChannelPreview(context, unavailable::add)
        try {
            preview.play(3, true)
            await {
                shadowOf(Looper.getMainLooper()).idle()
                unavailable.isNotEmpty() && manager.lastAbandonedAudioFocusListener != null
            }
            assertEquals(listOf(3), unavailable)
        } finally { preview.close() }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("Audio resources released before deadline", condition())
    }
}
