package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.AirPlayHid

internal object CarPlayMediaKeyMapper {
    fun handles(
        keyCode: Int,
        mappings: SteeringWheelKeyMappings = SteeringWheelKeyMappings.DEFAULT,
    ): Boolean = mappings.handles(keyCode)

    fun command(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        mappings: SteeringWheelKeyMappings = SteeringWheelKeyMappings.DEFAULT,
    ): SteeringWheelCommand? = mappings.commandFor(keyCode, action, repeatCount)

    fun mediaIndex(command: SteeringWheelCommand): Int? =
        when (command) {
            SteeringWheelCommand.PREVIOUS_TRACK -> AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX
            SteeringWheelCommand.NEXT_TRACK -> AirPlayHid.MEDIA_NEXT_TRACK_INDEX
            SteeringWheelCommand.SIRI -> null
        }

    fun mediaIndex(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        mappings: SteeringWheelKeyMappings = SteeringWheelKeyMappings.DEFAULT,
    ): Int? =
        when (val command = command(keyCode, action, repeatCount, mappings)) {
            null -> null
            else -> mediaIndex(command)
        }
}
