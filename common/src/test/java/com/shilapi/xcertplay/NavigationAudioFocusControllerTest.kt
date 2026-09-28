package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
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
            controller.update(16, NavigationAudioFocusGain.TRANSIENT),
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
            controller.update(10, NavigationAudioFocusGain.TRANSIENT),
        )
        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(10, NavigationAudioFocusGain.MAY_DUCK),
        )

        assertEquals(
            listOf(
                "request:10:TRANSIENT",
                "abandon",
                "request:10:MAY_DUCK",
            ),
            events,
        )
    }

    @Test
    fun transientFocusRemainsActiveWhenMusicDuckingIsDisabled() {
        val requestedFocus = mutableListOf<Pair<Int, NavigationAudioFocusGain>>()
        val controller = NavigationAudioFocusController(
            requestFocus = { streamType, focusGain ->
                requestedFocus.add(streamType to focusGain)
                true
            },
            abandonFocus = {},
        )

        assertEquals(
            NavigationAudioFocusResult.GRANTED,
            controller.update(10, NavigationAudioFocusGain.TRANSIENT),
        )
        assertEquals(listOf(10 to NavigationAudioFocusGain.TRANSIENT), requestedFocus)
    }
}
