package com.shilapi.xcertplay.media

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFocusCoordinatorTest {
    @Test
    fun mediaAndNavigationNeverRequestFocus() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        val focus = AudioFocusCoordinator(
            request = { _, stream, gain ->
                requests += stream to gain
                true
            },
            abandon = { releases++ },
        )

        focus.acquire("music", AudioChannel.MEDIA, 3)
        focus.acquire("navigation", AudioChannel.NAVIGATION, 10)
        focus.close()

        assertTrue(requests.isEmpty())
        assertEquals(0, releases)
    }

    @Test
    fun phoneAndAssistantAlwaysUseTransientFocusWithPhonePriority() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        val focus = AudioFocusCoordinator(
            request = { _, stream, gain ->
                requests += stream to gain
                true
            },
            abandon = { releases++ },
        )

        focus.acquire("siri", AudioChannel.ASSISTANT, 9)
        focus.acquire("phone", AudioChannel.PHONE, 6)
        focus.release("phone")
        focus.release("siri")

        assertEquals(
            listOf(
                9 to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                6 to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                9 to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            ),
            requests,
        )
        assertEquals(3, releases)
    }

    @Test
    fun repeatedOwnerDoesNotDuplicateFocusRequest() {
        val requests = mutableListOf<Pair<Int, Int>>()
        var releases = 0
        val focus = AudioFocusCoordinator(
            request = { _, stream, gain ->
                requests += stream to gain
                true
            },
            abandon = { releases++ },
        )

        focus.acquire("siri", AudioChannel.ASSISTANT, 9)
        focus.acquire("siri", AudioChannel.ASSISTANT, 9)
        focus.release("siri")

        assertEquals(
            listOf(9 to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT),
            requests,
        )
        assertEquals(1, releases)
    }

    @Test
    fun rejectedAndThrowingFocusRequestsDoNotInterruptPlaybackOrLeakOwnership() {
        var calls = 0
        var releases = 0
        val focus = AudioFocusCoordinator(
            request = { _, _, _ ->
                calls++
                when (calls) {
                    1 -> false
                    2 -> throw IllegalArgumentException("Unsupported stream")
                    else -> true
                }
            },
            abandon = { releases++ },
        )

        repeat(3) { focus.acquire(it, AudioChannel.PHONE, 6) }

        assertEquals(3, calls)
        focus.close()
        assertEquals(1, releases)
    }
}
