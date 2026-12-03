package com.geekplay.protocol.carlife

import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleNavigationButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeVehicleInputMapperTest {
    @Test
    fun mapsMediaAndVoiceSemanticsToCarLifeHardKeys() {
        val sent = mutableListOf<Int>()
        var playing: Boolean? = true
        val mapper = CarLifeVehicleInputMapper({ playing }) { keyCode ->
            sent += keyCode
            true
        }

        assertTrue(mapper.submit(VehicleInput.MediaPrevious))
        assertTrue(mapper.submit(VehicleInput.MediaNext))
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))
        playing = false
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))
        assertTrue(mapper.submit(VehicleInput.VoiceAssistant))
        assertTrue(mapper.submit(VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED)))
        assertTrue(mapper.submit(VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED)))

        assertEquals(
            listOf(
                CarLifeHardKeyCode.PREVIOUS_TRACK,
                CarLifeHardKeyCode.NEXT_TRACK,
                CarLifeHardKeyCode.MEDIA_STOP,
                CarLifeHardKeyCode.MEDIA_START,
                CarLifeHardKeyCode.VOICE_START,
                CarLifeHardKeyCode.VOICE_STOP,
                CarLifeHardKeyCode.VOICE_START,
                CarLifeHardKeyCode.VOICE_STOP,
            ),
            sent,
        )
    }

    @Test
    fun phoneStateRemainsAuthoritativeAfterEitherSuccessfulOrFailedCommands() {
        val attempted = mutableListOf<Int>()
        var accept = false
        var playing: Boolean? = true
        val mapper = CarLifeVehicleInputMapper({ playing }) { keyCode ->
            attempted += keyCode
            accept
        }

        assertFalse(mapper.submit(VehicleInput.MediaPlayPause))
        accept = true
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))
        playing = false
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))
        playing = null
        assertFalse(mapper.submit(VehicleInput.MediaPlayPause))

        assertEquals(
            listOf(CarLifeHardKeyCode.MEDIA_STOP, CarLifeHardKeyCode.MEDIA_STOP, CarLifeHardKeyCode.MEDIA_STOP, CarLifeHardKeyCode.MEDIA_START),
            attempted,
        )
    }

    @Test
    fun mapsBackPressAndRejectsUnsupportedCarLifeControls() {
        val sent = mutableListOf<Int>()
        var playing: Boolean? = true
        val mapper = CarLifeVehicleInputMapper({ playing }) { keyCode ->
            sent += keyCode
            true
        }

        assertTrue(
            mapper.submit(
                VehicleInput.NavigationButton(
                    VehicleNavigationButton.BACK,
                    VehicleButtonPhase.PRESSED,
                ),
            ),
        )
        assertTrue(
            mapper.submit(
                VehicleInput.NavigationButton(
                    VehicleNavigationButton.BACK,
                    VehicleButtonPhase.RELEASED,
                ),
            ),
        )
        assertFalse(
            mapper.submit(
                VehicleInput.NavigationButton(
                    VehicleNavigationButton.SELECT,
                    VehicleButtonPhase.PRESSED,
                ),
            ),
        )
        assertFalse(mapper.submit(VehicleInput.Rotary(1)))

        assertEquals(listOf(CarLifeHardKeyCode.BACK), sent)
    }
}
