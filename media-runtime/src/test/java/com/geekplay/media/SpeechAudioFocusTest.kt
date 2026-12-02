package com.geekplay.media

import com.geekplay.platform.android.audio.SpeechAudioRoutes
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechAudioFocusTest {
    @Test
    fun requestsAssistantAndPhoneRoutesAndReturnsFocusToAnActiveAssistantAfterTheCall() {
        val changes = mutableListOf<Int?>()
        val focus = SpeechAudioFocus(
            routes = SpeechAudioRoutes(assistant = 9, phone = 6),
            request = { changes.add(it) },
            abandon = { changes.add(null) },
        )
        focus.start(100, AudioStreamRole.MAIN_MEDIA)
        focus.start(101, AudioStreamRole.NAVIGATION)
        focus.start(103, AudioStreamRole.ASSISTANT)
        focus.start(104, AudioStreamRole.PHONE)
        focus.stop(104)
        focus.close()
        assertEquals(listOf(9, null, 6, null, 9, null), changes)
    }
}
