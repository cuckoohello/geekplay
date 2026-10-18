package com.geekplay.protocol.carlife

import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleNavigationButton

internal class CarLifeVehicleInputMapper(
    private val sendHardKey: (Int) -> Boolean,
) : VehicleInputSink {
    private var mediaPlaying = true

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
                sendHardKey(CarLifeHardKeyCode.VOICE_START) &&
                    sendHardKey(CarLifeHardKeyCode.VOICE_STOP)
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
        val nextPlaying = !mediaPlaying
        val sent = sendHardKey(
            if (nextPlaying) {
                CarLifeHardKeyCode.MEDIA_START
            } else {
                CarLifeHardKeyCode.MEDIA_STOP
            },
        )
        if (sent) mediaPlaying = nextPlaying
        return sent
    }

    private fun mapNavigationButton(input: VehicleInput.NavigationButton): Boolean =
        when {
            input.button != VehicleNavigationButton.BACK -> false
            input.phase == VehicleButtonPhase.PRESSED ->
                sendHardKey(CarLifeHardKeyCode.BACK)
            else -> true
        }
}
