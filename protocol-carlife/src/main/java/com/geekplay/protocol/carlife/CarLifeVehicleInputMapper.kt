package com.geekplay.protocol.carlife

import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleNavigationButton

internal class CarLifeVehicleInputMapper(
    private val isMediaPlaying: () -> Boolean?,
    private val sendHardKey: (Int) -> Boolean,
) : VehicleInputSink {

    @Synchronized
    override fun submit(input: VehicleInput): Boolean =
        when (input) {
            VehicleInput.MediaPrevious ->
                sendHardKey(CarLifeHardKeyCode.PREVIOUS_TRACK)
            VehicleInput.MediaNext ->
                sendHardKey(CarLifeHardKeyCode.NEXT_TRACK)
            VehicleInput.MediaPlayPause ->
                toggleMedia()
            VehicleInput.VoiceAssistant ->
                // One-shot voice activation has no release event. CarPlay sends a single Siri
                // request; sending VOICE_STOP immediately after VOICE_START cancels the phone's
                // recognition before the user can speak.
                sendHardKey(CarLifeHardKeyCode.VOICE_START)
            is VehicleInput.VoiceButton ->
                sendHardKey(
                    if (input.phase == VehicleButtonPhase.PRESSED) {
                        CarLifeHardKeyCode.VOICE_START
                    } else {
                        CarLifeHardKeyCode.VOICE_STOP
                    },
                )
            is VehicleInput.NavigationButton ->
                mapNavigationButton(input)
            is VehicleInput.Rotary ->
                false
        }

    private fun toggleMedia(): Boolean {
        val playing = isMediaPlaying() ?: return false
        return sendHardKey(if (playing) CarLifeHardKeyCode.MEDIA_STOP else CarLifeHardKeyCode.MEDIA_START)
    }

    private fun mapNavigationButton(input: VehicleInput.NavigationButton): Boolean =
        when {
            input.button != VehicleNavigationButton.BACK -> false
            input.phase == VehicleButtonPhase.PRESSED ->
                sendHardKey(CarLifeHardKeyCode.BACK)
            else -> true
        }
}
