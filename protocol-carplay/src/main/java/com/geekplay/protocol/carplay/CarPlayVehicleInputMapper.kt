package com.geekplay.protocol.carplay

import com.geekplay.airplay.AirPlayHid
import com.geekplay.airplay.AirPlayKnobState
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleNavigationButton

internal class CarPlayVehicleInputMapper(
    private val sendMedia: (Int) -> Boolean,
    private val requestVoiceAssistant: () -> Boolean,
    private val sendKnob: (AirPlayKnobState, Boolean) -> Boolean,
) : VehicleInputSink {
    override fun submit(input: VehicleInput): Boolean =
        when (input) {
            VehicleInput.MediaPrevious ->
                sendMedia(AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX)
            VehicleInput.MediaNext ->
                sendMedia(AirPlayHid.MEDIA_NEXT_TRACK_INDEX)
            VehicleInput.MediaPlayPause ->
                sendMedia(AirPlayHid.MEDIA_PLAY_PAUSE_INDEX)
            VehicleInput.VoiceAssistant ->
                requestVoiceAssistant()
            is VehicleInput.VoiceButton ->
                if (input.phase == VehicleButtonPhase.PRESSED) {
                    requestVoiceAssistant()
                } else {
                    true
                }
            is VehicleInput.Rotary ->
                sendKnob(AirPlayKnobState(wheel = input.detents), true)
            is VehicleInput.NavigationButton ->
                sendNavigationButton(input)
        }

    private fun sendNavigationButton(input: VehicleInput.NavigationButton): Boolean {
        val pressed = input.phase == VehicleButtonPhase.PRESSED
        val state = when (input.button) {
            VehicleNavigationButton.SELECT -> AirPlayKnobState(select = pressed)
            VehicleNavigationButton.BACK -> AirPlayKnobState(back = pressed)
            VehicleNavigationButton.HOME -> AirPlayKnobState(home = pressed)
        }
        return sendKnob(state, false)
    }
}
