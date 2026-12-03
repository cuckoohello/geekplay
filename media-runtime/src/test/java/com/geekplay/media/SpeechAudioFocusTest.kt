package com.geekplay.media

import android.media.AudioManager
import com.geekplay.vehicle.audio.AudioOutputRoute
import com.geekplay.vehicle.audio.AudioOutputSettings
import com.geekplay.vehicle.audio.AudioOutputRole
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechAudioFocusTest {
    @Test
    fun requestsAssistantAndPhoneRoutesAndReturnsFocusToAnActiveAssistantAfterTheCall() {
        val changes = mutableListOf<Int?>()
        val focus = SpeechAudioFocus(
            outputs = AudioOutputSettings(assistant = AudioOutputRoute(9, true), phone = AudioOutputRoute(6, true)),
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

    @Test
    fun channelOverridesDoNotImplicitlyEnableFocusAndLiveSwitchesReleaseAndRestoreIt() {
        val changes = mutableListOf<Int?>()
        val disabled = AudioOutputSettings(assistant = AudioOutputRoute(9), phone = AudioOutputRoute(6))
        val focus = SpeechAudioFocus(disabled, { changes.add(it) }, { changes.add(null) })
        focus.start(103, AudioStreamRole.ASSISTANT)
        focus.start(104, AudioStreamRole.PHONE)
        assertEquals(emptyList<Int?>(), changes)
        focus.update(disabled.withFocus(AudioOutputRole.ASSISTANT, true))
        focus.update(disabled.withFocus(AudioOutputRole.ASSISTANT, true).withFocus(AudioOutputRole.PHONE, true))
        focus.update(disabled)
        focus.update(disabled.withFocus(AudioOutputRole.PHONE, true))
        focus.stop(104)
        focus.close()
        assertEquals(listOf(9, null, 6, null, 6, null), changes)
    }

    @Test
    fun enabledFocusUsesPublicAndroidStreamsWhenChannelsAreNotOverridden() {
        val changes = mutableListOf<Int?>()
        val focus = SpeechAudioFocus(
            AudioOutputSettings(assistant = AudioOutputRoute(requestFocus = true), phone = AudioOutputRoute(requestFocus = true)),
            { changes.add(it) }, { changes.add(null) },
        )
        focus.start(103, AudioStreamRole.ASSISTANT)
        focus.start(104, AudioStreamRole.PHONE)
        focus.stop(104)
        focus.stop(103)
        assertEquals(listOf(AudioManager.STREAM_MUSIC, null, AudioManager.STREAM_VOICE_CALL, null, AudioManager.STREAM_MUSIC, null), changes)
    }

    @Test
    fun deniedFocusIsNotTreatedAsHeldOrAbandoned() {
        val changes = mutableListOf<Int?>()
        val focus = SpeechAudioFocus(AudioOutputSettings(phone = AudioOutputRoute(6, true)),
            { changes.add(it); false }, { changes.add(null) })
        focus.start(104, AudioStreamRole.PHONE)
        focus.stop(104)
        focus.close()
        assertEquals(listOf(6), changes)
    }
}
