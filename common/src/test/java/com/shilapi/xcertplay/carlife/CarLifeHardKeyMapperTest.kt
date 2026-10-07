package com.shilapi.xcertplay.carlife

import android.view.KeyEvent
import com.shilapi.xcertplay.SteeringWheelKeyMappings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLifeHardKeyMapperTest {
    private val mapper = CarLifeHardKeyMapper()

    @Test
    fun previousAndNextAreSentOnlyOnInitialKeyDown() {
        assertEquals(
            CarLifeHardKeyCode.PREVIOUS_TRACK,
            mapper.protocolKey(
                KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                KeyEvent.ACTION_DOWN,
                0,
                SteeringWheelKeyMappings.DEFAULT,
            ),
        )
        assertEquals(
            CarLifeHardKeyCode.NEXT_TRACK,
            mapper.protocolKey(
                KeyEvent.KEYCODE_MEDIA_NEXT,
                KeyEvent.ACTION_DOWN,
                0,
                SteeringWheelKeyMappings.DEFAULT,
            ),
        )
        assertNull(
            mapper.protocolKey(
                KeyEvent.KEYCODE_MEDIA_NEXT,
                KeyEvent.ACTION_DOWN,
                1,
                SteeringWheelKeyMappings.DEFAULT,
            ),
        )
    }

    @Test
    fun playPauseAlternatesExplicitCarLifeCommands() {
        assertEquals(CarLifeHardKeyCode.MEDIA_STOP, mapper.toggleMedia())
        assertEquals(CarLifeHardKeyCode.MEDIA_START, mapper.toggleMedia())
    }

    @Test
    fun voiceKeySendsStartAndStop() {
        assertEquals(
            CarLifeHardKeyCode.VOICE_START,
            mapper.protocolKey(
                KeyEvent.KEYCODE_VOICE_ASSIST,
                KeyEvent.ACTION_DOWN,
                0,
                SteeringWheelKeyMappings.DEFAULT,
            ),
        )
        assertEquals(
            CarLifeHardKeyCode.VOICE_STOP,
            mapper.protocolKey(
                KeyEvent.KEYCODE_VOICE_ASSIST,
                KeyEvent.ACTION_UP,
                0,
                SteeringWheelKeyMappings.DEFAULT,
            ),
        )
    }
}
