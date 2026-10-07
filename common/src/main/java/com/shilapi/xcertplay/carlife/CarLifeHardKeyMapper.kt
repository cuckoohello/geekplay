package com.shilapi.xcertplay.carlife

import android.view.KeyEvent
import com.shilapi.xcertplay.SteeringWheelCommand
import com.shilapi.xcertplay.SteeringWheelKeyMappings

internal class CarLifeHardKeyMapper {
    private var mediaPlaying = true

    fun protocolKey(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        mappings: SteeringWheelKeyMappings,
    ): Int? {
        if (repeatCount != 0) return null
        val command = mappings.bindings[keyCode] ?: return null
        return when (command) {
            SteeringWheelCommand.PREVIOUS_TRACK ->
                CarLifeHardKeyCode.PREVIOUS_TRACK.takeIf { action == KeyEvent.ACTION_DOWN }
            SteeringWheelCommand.NEXT_TRACK ->
                CarLifeHardKeyCode.NEXT_TRACK.takeIf { action == KeyEvent.ACTION_DOWN }
            SteeringWheelCommand.PLAY_PAUSE -> if (action == KeyEvent.ACTION_DOWN) {
                toggleMedia()
            } else {
                null
            }
            SteeringWheelCommand.SIRI -> when (action) {
                KeyEvent.ACTION_DOWN -> CarLifeHardKeyCode.VOICE_START
                KeyEvent.ACTION_UP -> CarLifeHardKeyCode.VOICE_STOP
                else -> null
            }
        }
    }

    fun toggleMedia(): Int {
        mediaPlaying = !mediaPlaying
        return if (mediaPlaying) {
            CarLifeHardKeyCode.MEDIA_START
        } else {
            CarLifeHardKeyCode.MEDIA_STOP
        }
    }
}
