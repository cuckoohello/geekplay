package com.shilapi.xcertplay.media

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

class AudioFocusCoordinatorTest {
    @Test fun sharesRequestsUntilTheLastEligibleTrackStops() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        var listener: AudioManager.OnAudioFocusChangeListener? = null
        val focus = AudioFocusCoordinator(true,
            { callback, stream, gain -> listener = callback; requests += stream to gain; true },
            { releases++ })
        val volumes = mutableListOf<Float>()
        focus.acquire("music", AudioChannel.MEDIA, 3, volumes::add)
        focus.acquire("compatibility", AudioChannel.MEDIA, 3) {}
        focus.acquire("navigation", AudioChannel.NAVIGATION, 10) { fail("Navigation is independent") }
        assertEquals(listOf(3 to AudioManager.AUDIOFOCUS_GAIN), requests)
        listener!!.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        focus.acquire("music2", AudioChannel.MEDIA, 3, volumes::add)
        assertEquals(listOf(1f, 0.2f, 0.2f), volumes)
        listener!!.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1f, volumes.last())
        focus.release("music")
        focus.release("compatibility")
        assertEquals(0, releases)
        focus.release("music2")
        assertEquals(1, releases)
        focus.close()
        assertEquals(1, releases)
        focus.acquire("late", AudioChannel.MEDIA, 3) { fail("Sink closed") }
    }

    @Test fun phoneAndSiriTemporarilyTakePriorityOverMusic() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        val focus = AudioFocusCoordinator(true, { _, stream, gain ->
            requests += stream to gain; true
        }, { releases++ })
        focus.acquire("music", AudioChannel.MEDIA, 6) {}
        focus.acquire("siri", AudioChannel.ASSISTANT, 0) {}
        focus.acquire("phone", AudioChannel.PHONE, 0) {}
        focus.release("phone")
        focus.release("siri")
        assertEquals(listOf(6 to 1, 0 to 2, 0 to 2, 0 to 2, 6 to 1), requests)
        assertEquals(4, releases)
        focus.close()
        assertEquals(5, releases)
    }

    @Test fun requiredAssistantFocusBypassesDisabledSharedFocusWithFirmwareGain() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        val focus = AudioFocusCoordinator(
            sharedFocusEnabled = false,
            request = { _, stream, gain ->
                requests += stream to gain
                true
            },
            abandon = { releases++ },
            assistantFocusRequired = true,
        )

        focus.acquire("music", AudioChannel.MEDIA, 3) { fail("Media focus is disabled") }
        focus.acquire("siri", AudioChannel.ASSISTANT, 9) {}

        assertEquals(
            listOf(9 to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT),
            requests,
        )
        focus.release("siri")
        assertEquals(1, releases)
    }

    @Test fun disabledRejectedAndThrowingFocusDoNotInterruptPlaybackOrLeakOwnership() {
        AudioFocusCoordinator(false, { _, _, _ -> fail("Disabled"); false },
            { fail("No request") }).acquire("media", AudioChannel.MEDIA, 3) { fail("Disabled") }
        var calls = 0
        var releases = 0
        val focus = AudioFocusCoordinator(true, { _, _, _ ->
            calls++
            when (calls) {
                1 -> false
                2 -> throw IllegalArgumentException("Unsupported stream")
                else -> true
            }
        }, { releases++ })
        repeat(3) { focus.acquire(it, AudioChannel.MEDIA, 3) {} }
        assertEquals(3, calls)
        focus.close()
        assertEquals(1, releases)
    }
}
