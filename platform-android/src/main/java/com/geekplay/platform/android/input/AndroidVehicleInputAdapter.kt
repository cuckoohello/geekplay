package com.geekplay.platform.android.input

import android.view.KeyEvent
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink

enum class AndroidVehicleKeyCommand {
    MEDIA_PREVIOUS,
    MEDIA_NEXT,
    MEDIA_PLAY_PAUSE,
    VOICE_ASSISTANT,
}

data class AndroidVehicleKeyBindings(
    val commands: Map<Int, AndroidVehicleKeyCommand>,
) {
    companion object {
        val DEFAULT = AndroidVehicleKeyBindings(
            mapOf(
                KeyEvent.KEYCODE_MEDIA_REWIND to AndroidVehicleKeyCommand.MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to AndroidVehicleKeyCommand.MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_NEXT to AndroidVehicleKeyCommand.MEDIA_NEXT,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to AndroidVehicleKeyCommand.MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_VOICE_ASSIST to AndroidVehicleKeyCommand.VOICE_ASSISTANT,
                KeyEvent.KEYCODE_ASSIST to AndroidVehicleKeyCommand.VOICE_ASSISTANT,
            ),
        )
    }
}

class AndroidVehicleInputAdapter(
    private val sink: VehicleInputSink,
    private val bindings: AndroidVehicleKeyBindings = AndroidVehicleKeyBindings.DEFAULT,
) {
    private val acceptedKeyDowns = mutableSetOf<Int>()

    fun onKeyEvent(event: KeyEvent): Boolean =
        onKeyEvent(event.keyCode, event.action, event.repeatCount)

    @Synchronized
    internal fun onKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ): Boolean {
        val command = bindings.commands[keyCode] ?: return false
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount != 0 || keyCode in acceptedKeyDowns) {
                    keyCode in acceptedKeyDowns
                } else {
                    val accepted = sink.submit(command.pressedInput())
                    if (accepted) acceptedKeyDowns += keyCode
                    accepted
                }
            }
            KeyEvent.ACTION_UP -> {
                if (!acceptedKeyDowns.remove(keyCode)) {
                    false
                } else {
                    if (command == AndroidVehicleKeyCommand.VOICE_ASSISTANT) {
                        sink.submit(VehicleInput.VoiceButton(VehicleButtonPhase.RELEASED))
                    }
                    true
                }
            }
            else -> false
        }
    }

    @Synchronized
    fun reset() {
        acceptedKeyDowns.clear()
    }
}

private fun AndroidVehicleKeyCommand.pressedInput(): VehicleInput =
    when (this) {
        AndroidVehicleKeyCommand.MEDIA_PREVIOUS -> VehicleInput.MediaPrevious
        AndroidVehicleKeyCommand.MEDIA_NEXT -> VehicleInput.MediaNext
        AndroidVehicleKeyCommand.MEDIA_PLAY_PAUSE -> VehicleInput.MediaPlayPause
        AndroidVehicleKeyCommand.VOICE_ASSISTANT ->
            VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED)
    }
