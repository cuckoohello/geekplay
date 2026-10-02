package com.shilapi.xcertplay

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationAudioFocusControllerTest {
    @Test
    fun repeatedLifecycleEventsRequestAndAbandonFocusOnce() {
        val requestedFocus = mutableListOf<Pair<Int, NavigationAudioFocusGain>>()
        var abandonCount = 0
        val controller = NavigationAudioFocusController(
            requestFocus = { streamType, focusGain ->
                requestedFocus.add(streamType to focusGain)
                true
            },
            abandonFocus = { abandonCount += 1 },
        )

        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(10, NavigationAudioFocusGain.MAY_DUCK),
        )
        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(10, NavigationAudioFocusGain.MAY_DUCK),
        )
        controller.deactivate()
        controller.deactivate()

        assertEquals(listOf(10 to NavigationAudioFocusGain.MAY_DUCK), requestedFocus)
        assertEquals(1, abandonCount)
    }

    @Test
    fun rejectedFocusIsNotAbandonedLater() {
        var abandonCount = 0
        val controller = NavigationAudioFocusController(
            requestFocus = { _, _ -> false },
            abandonFocus = { abandonCount += 1 },
        )

        assertEquals(
            NavigationAudioFocusResult.REJECTED,
            controller.update(16, NavigationAudioFocusGain.MAY_DUCK),
        )
        controller.deactivate()

        assertEquals(0, abandonCount)
    }

    @Test
    fun changingAnActiveFocusRequestReplacesIt() {
        val events = mutableListOf<String>()
        val controller = NavigationAudioFocusController(
            requestFocus = { streamType, focusGain ->
                events.add("request:$streamType:$focusGain")
                true
            },
            abandonFocus = { events.add("abandon") },
        )

        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(10, NavigationAudioFocusGain.MAY_DUCK),
        )
        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(16, NavigationAudioFocusGain.MAY_DUCK),
        )

        assertEquals(
            listOf(
                "request:10:MAY_DUCK",
                "abandon",
                "request:16:MAY_DUCK",
            ),
            events,
        )
    }

    @Test
    fun directMixingUsesOriginalModeOneWithoutRequestingAndroidFocus() {
        val style = navigationMixingStyle(
            isGkui = false,
            duckingEnabled = false,
        )

        assertEquals(NavigationMixingStyle.DIRECT, style)
        assertEquals(1, style.originalMode)
        assertNull(style.focusGain)
    }

    @Test
    fun duckingUsesOriginalModeThreeAndMayDuckFocus() {
        val style = navigationMixingStyle(
            isGkui = false,
            duckingEnabled = true,
        )

        assertEquals(NavigationMixingStyle.DUCK, style)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, style.originalMode)
        assertEquals(
            NavigationAudioFocusGain.MAY_DUCK,
            style.focusGain,
        )
    }

    @Test
    fun gkuiAlwaysUsesMayDuckFocusRegardlessOfSetting() {
        listOf(false, true).forEach { duckingEnabled ->
            val style = navigationMixingStyle(
                isGkui = true,
                duckingEnabled = duckingEnabled,
            )

            assertEquals(NavigationMixingStyle.DUCK, style)
            assertEquals(NavigationAudioFocusGain.MAY_DUCK, style.focusGain)
        }
    }

    @Test
    fun navigationMixingStylesExcludeTransientPauseMode() {
        assertEquals(
            setOf(1, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
            NavigationMixingStyle.entries.map { it.originalMode }.toSet(),
        )
    }
}
