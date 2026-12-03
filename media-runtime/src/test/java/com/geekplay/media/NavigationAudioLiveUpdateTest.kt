package com.geekplay.media

import android.content.Context
import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class NavigationAudioLiveUpdateTest {
    @Test
    fun activeOemNavigationFocusCanBeDisabledAndEnabledWithoutLosingTheStrategyHint() {
        val context = RuntimeEnvironment.getApplication()
        val audio = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val enabled = com.geekplay.vehicle.audio.AudioOutputSettings(
            navigation = com.geekplay.vehicle.audio.AudioOutputRoute(10, true))
        val sink = AndroidMediaSink(context,
            navigationAudioOutputPlan = NavigationAudioOutputPlan(10, NavigationAudioFocusGain.MAY_DUCK, true),
            audioOutputs = enabled, streamRoles = MetadataMediaStreamRoles)
        try {
            sink.onAudioStarted(1, AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 0, "navigation"), 0)
            val requested = audio.lastAudioFocusRequest
            assertEquals(10, requested.streamType)
            sink.updateAudioOutputs(enabled.withFocus(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION, false))
            assertSame(requested.listener, audio.lastAbandonedAudioFocusListener)
            sink.updateAudioOutputs(enabled)
            assertEquals(10, audio.lastAudioFocusRequest.streamType)
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, audio.lastAudioFocusRequest.durationHint)
            assertThrows(IllegalArgumentException::class.java) {
                sink.updateAudioOutputs(enabled.with(com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION, 19))
            }
            sink.onAudioStopped(1)
            assertSame(audio.lastAudioFocusRequest.listener, audio.lastAbandonedAudioFocusListener)
        } finally { sink.close() }
    }
    @Test
    fun activeNavigationChangesFocusWithoutRestartingTheStream() {
        val context = RuntimeEnvironment.getApplication()
        val audio = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val mix = NavigationAudioOutputPlan(AudioManager.STREAM_MUSIC, null)
        val duck = mix.copy(focusGain = NavigationAudioFocusGain.MAY_DUCK)
        val sink = AndroidMediaSink(context, navigationAudioOutputPlan = mix, streamRoles = MetadataMediaStreamRoles)
        try {
            val guidance = AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 0, "navigation")
            sink.onAudioStarted(type = 1, format = guidance, firstSample = 0)
            assertNull(audio.lastAudioFocusRequest)

            sink.updateNavigationAudioOutputPlan(duck)
            val requested = audio.lastAudioFocusRequest
            assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, requested.durationHint)

            sink.updateNavigationAudioOutputPlan(mix)
            assertSame(requested.listener, audio.lastAbandonedAudioFocusListener)
        } finally {
            sink.close()
        }
    }
}
