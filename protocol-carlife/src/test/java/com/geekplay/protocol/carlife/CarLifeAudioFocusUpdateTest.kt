package com.geekplay.protocol.carlife

import android.content.Context
import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.vehicle.audio.AudioOutputRole
import com.geekplay.vehicle.audio.AudioOutputRoute
import com.geekplay.vehicle.audio.AudioOutputSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class CarLifeAudioFocusUpdateTest {
    @Test
    fun navigationAndAssistantUseSharedChannelsAndRestoreFocusAfterLiveDisable() {
        val context = RuntimeEnvironment.getApplication()
        val audio = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        for ((stream, role, channel) in listOf(
            Triple(CarLifeAudioStream.TTS, AudioOutputRole.NAVIGATION, AudioManager.STREAM_MUSIC),
            Triple(CarLifeAudioStream.VOICE_RECOGNITION, AudioOutputRole.ASSISTANT, AudioManager.STREAM_VOICE_CALL),
        )) {
            // Stock Android does not implement GKUI's private streams; exercise public user overrides.
            val settings = AudioOutputSettings(navigation = AudioOutputRoute(AudioManager.STREAM_MUSIC, true),
                assistant = AudioOutputRoute(AudioManager.STREAM_VOICE_CALL, true))
            val renderer = AndroidCarLifeAudioRenderer(context, audioOutputs = settings,
                navigationAudioOutputPlan = NavigationAudioOutputPlan(AudioManager.STREAM_MUSIC, NavigationAudioFocusGain.MAY_DUCK, true))
            val previous = audio.lastAudioFocusRequest
            var worker: Thread? = null
            try {
                renderer.configure(stream, CarLifeAudioConfig(16_000, 1, 16))
                val outputs = org.robolectric.util.ReflectionHelpers.getField<java.util.concurrent.ConcurrentHashMap<CarLifeAudioStream, Any>>(renderer, "outputs")
                worker = org.robolectric.util.ReflectionHelpers.getField(requireNotNull(outputs[stream]), "worker")
                val deadline = System.nanoTime() + 2_000_000_000L
                while (audio.lastAudioFocusRequest === previous && System.nanoTime() < deadline) Thread.sleep(5)
                val requested = audio.lastAudioFocusRequest
                assertNotSame(previous, requested)
                assertEquals(channel, requested.streamType)
                assertEquals(if (stream == CarLifeAudioStream.TTS) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                    else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, requested.durationHint)
                renderer.updateAudioOutputs(settings.withFocus(role, false))
                assertSame(requested.listener, audio.lastAbandonedAudioFocusListener)
                renderer.updateAudioOutputs(settings)
                assertNotSame(requested, audio.lastAudioFocusRequest)
                assertEquals(channel, audio.lastAudioFocusRequest.streamType)
                assertThrows(IllegalArgumentException::class.java) { renderer.updateAudioOutputs(settings.with(role, 19)) }
            } finally {
                renderer.close()
                worker?.join(1_000)
                assertFalse(worker?.isAlive == true)
            }
        }
    }
}
