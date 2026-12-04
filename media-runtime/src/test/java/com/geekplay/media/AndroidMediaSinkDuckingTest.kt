package com.geekplay.media

import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidMediaSinkDuckingTest {
    @Test
    fun softwarePlanAppliesDuckCommandsAndHardwarePlanLeavesThemToTheVehicle() {
        val software = sink(NavigationAudioPolicy.SOFTWARE)
        software.onAudioDuck(true, mapOf("volume" to -14.0, "durationMs" to 20))
        assertTrue(ducking(software).ducked)
        software.onAudioDuck(false, mapOf("durationMs" to 20))
        assertFalse(ducking(software).ducked)
        software.close()

        val hardware = sink(NavigationAudioPolicy.HARDWARE)
        hardware.onAudioDuck(true, mapOf("volume" to -14.0, "durationMs" to 20))
        assertFalse(ducking(hardware).ducked)
        hardware.close()
    }

    private fun sink(policy: NavigationAudioPolicy) = AndroidMediaSink(
        context = RuntimeEnvironment.getApplication(),
        navigationAudioOutputPlan = NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = NavigationAudioFocusGain.MAY_DUCK,
            ducking = policy,
        ),
        streamRoles = MetadataMediaStreamRoles,
    )

    private fun ducking(sink: AndroidMediaSink): MediaDucking =
        AndroidMediaSink::class.java.getDeclaredField("mediaDucking").apply { isAccessible = true }
            .get(sink) as MediaDucking
}
