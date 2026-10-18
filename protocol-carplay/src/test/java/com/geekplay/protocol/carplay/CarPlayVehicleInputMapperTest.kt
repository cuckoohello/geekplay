package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayHid
import com.geekplay.airplay.AirPlayKnobState
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleNavigationButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayVehicleInputMapperTest {
    private val media = mutableListOf<Int>()
    private var voiceRequests = 0
    private val knob = mutableListOf<Pair<AirPlayKnobState, Boolean>>()
    private val mapper = CarPlayVehicleInputMapper(
        sendMedia = { media += it; true },
        requestVoiceAssistant = { voiceRequests++; true },
        sendKnob = { state, momentary -> knob += state to momentary; true },
    )

    @Test
    fun mapsMediaSemanticsToCarPlayHidIndexes() {
        assertTrue(mapper.submit(VehicleInput.MediaPrevious))
        assertTrue(mapper.submit(VehicleInput.MediaNext))
        assertTrue(mapper.submit(VehicleInput.MediaPlayPause))

        assertEquals(
            listOf(
                AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX,
                AirPlayHid.MEDIA_NEXT_TRACK_INDEX,
                AirPlayHid.MEDIA_PLAY_PAUSE_INDEX,
            ),
            media,
        )
    }

    @Test
    fun voiceInvocationAndPressRequestSiriButReleaseDoesNotRepeatIt() {
        assertTrue(mapper.submit(VehicleInput.VoiceAssistant))
        assertTrue(mapper.submit(VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED)))
        assertTrue(mapper.submit(VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED)))

        assertEquals(2, voiceRequests)
    }

    @Test
    fun mapsRotaryAndNavigationButtonsWithoutInventingKeyCodes() {
        assertTrue(mapper.submit(VehicleInput.Rotary(-3)))
        assertTrue(
            mapper.submit(
                VehicleInput.NavigationButton(
                    VehicleNavigationButton.SELECT,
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
        assertTrue(
            mapper.submit(
                VehicleInput.NavigationButton(
                    VehicleNavigationButton.HOME,
                    VehicleButtonPhase.PRESSED,
                ),
            ),
        )

        assertEquals(
            listOf(
                AirPlayKnobState(wheel = -3) to true,
                AirPlayKnobState(select = true) to false,
                AirPlayKnobState(back = false) to false,
                AirPlayKnobState(home = true) to false,
            ),
            knob,
        )
    }
}
