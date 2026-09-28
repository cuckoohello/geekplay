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
    }

    @Test
    fun consumesReleaseButDoesNotRepeatTrackCommands() {
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_MEDIA_REWIND))
        assertTrue(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertFalse(CarPlayMediaKeyMapper.handles(KeyEvent.KEYCODE_VOLUME_UP))
        assertNull(
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_UP, 0),
        )
        assertNull(
            CarPlayMediaKeyMapper.mediaIndex(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.ACTION_DOWN, 1),
        )
    }
}
