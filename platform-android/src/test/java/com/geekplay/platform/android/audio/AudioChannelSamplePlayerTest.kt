package com.geekplay.platform.android.audio

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class AudioChannelSamplePlayerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Test
    fun sampleRequestsTheSelectedStreamAndReleasesFocusAfterThreeSeconds() {
        var ended = 0
        val volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val player = AudioChannelSamplePlayer(context) { ended++ }
        assertEquals(AudioChannelSampleResult.Playing, player.play(3))
        val focus = shadowOf(manager).lastAudioFocusRequest
        assertEquals(3, focus.streamType)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, focus.durationHint)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_999))
        assertEquals(0, ended)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        assertEquals(1, ended)
        assertSame(focus.listener, shadowOf(manager).lastAbandonedAudioFocusListener)
        assertEquals(volume, manager.getStreamVolume(AudioManager.STREAM_MUSIC))
        player.close()
    }

    @Test
    fun switchingAndClosingCancelThePreviousSampleDeadline() {
        var ended = 0
        val player = AudioChannelSamplePlayer(context) { ended++ }
        assertEquals(AudioChannelSampleResult.Playing, player.play(3))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(AudioChannelSampleResult.Playing, player.play(6))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(0, ended)
        player.close()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
        assertEquals(0, ended)
        assertSame(shadowOf(manager).lastAudioFocusRequest.listener, shadowOf(manager).lastAbandonedAudioFocusListener)
    }

    @Test
    fun rejectedFocusDoesNotPlayOrScheduleCompletion() {
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        var ended = 0
        val player = AudioChannelSamplePlayer(context) { ended++ }
        assertEquals(AudioChannelSampleResult.FocusRejected, player.play(3))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        assertEquals(0, ended)
        assertNull(shadowOf(manager).lastAbandonedAudioFocusListener)
        player.close()
    }

    @Test
    fun outputFailureReleasesFocusAndReportsTheError() {
        ShadowAudioTrack.enableIllegalStateOnPlay(true)
        try {
            val player = AudioChannelSamplePlayer(context) {}
            assertTrue(player.play(3) is AudioChannelSampleResult.Failed)
            assertSame(shadowOf(manager).lastAudioFocusRequest.listener, shadowOf(manager).lastAbandonedAudioFocusListener)
            player.close()
        } finally { ShadowAudioTrack.enableIllegalStateOnPlay(false) }
    }
}
