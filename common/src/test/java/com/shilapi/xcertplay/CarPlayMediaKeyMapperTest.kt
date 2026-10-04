package com.shilapi.xcertplay

import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.AirPlayHid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayMediaKeyMapperTest {
    @Test
    fun mapsE01MediaButtonsToCarPlayTrackCommands() {
        assertEquals(
            AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX,
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX,
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            AirPlayHid.MEDIA_NEXT_TRACK_INDEX,
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 0),
        )
        assertEquals(
            AirPlayHid.MEDIA_PLAY_PAUSE_INDEX,
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN, 0),
        )
    }

    @Test
    fun consumesMappedMediaAndVoiceKeysWithoutRepeatingCommands() {
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_MEDIA_REWIND))
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_VOICE_ASSIST))
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_ASSIST))
        assertFalse(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_UP, 0),
        )
        assertNull(
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 1),
        )
    }

    @Test
    fun voiceAssistMapsToSiriByDefault() {
        assertEquals(
            SteeringWheelCommand.SIRI,
            CarPlayMediaKeyMapper.command(
                KeyEvent.KEYCODE_VOICE_ASSIST,
                KeyEvent.ACTION_DOWN,
                0,
            ),
        )
        assertNull(CarPlayMediaKeyMapper.mediaIndex(SteeringWheelCommand.SIRI))
    }

    @Test
    fun customMappingReassignsAConflictingKey() {
        val mappings = SteeringWheelKeyMappings.DEFAULT
            .withKeyCodes(
                SteeringWheelCommand.PREVIOUS_TRACK,
                listOf(KeyEvent.KEYCODE_MEDIA_NEXT),
            )

        assertEquals(
            SteeringWheelCommand.PREVIOUS_TRACK,
            mappings.commandFor(
                KeyEvent.KEYCODE_MEDIA_NEXT,
                KeyEvent.ACTION_DOWN,
                0,
            ),
        )
        assertTrue(mappings.keyCodesFor(SteeringWheelCommand.NEXT_TRACK).isEmpty())
        assertFalse(mappings.handles(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
    }
}
