package com.geekplay.platform.android.input

import android.view.KeyEvent
import com.geekplay.vehicle.input.VehicleButtonPhase
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputCommand
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.pressedInput

data class AndroidVehicleKeyBindings(
    val commands: Map<Int, VehicleInputCommand>,
) {
    companion object {
        val DEFAULT = AndroidVehicleKeyBindings(
            mapOf(
                KeyEvent.KEYCODE_MEDIA_REWIND to VehicleInputCommand.MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to VehicleInputCommand.MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_NEXT to VehicleInputCommand.MEDIA_NEXT,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to VehicleInputCommand.MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_VOICE_ASSIST to VehicleInputCommand.VOICE_ASSISTANT,
                KeyEvent.KEYCODE_ASSIST to VehicleInputCommand.VOICE_ASSISTANT,
            ),
        )
    }
}

class AndroidVehicleInputAdapter(
    private val sink: VehicleInputSink,
    initialBindings: AndroidVehicleKeyBindings = AndroidVehicleKeyBindings.DEFAULT,
    private val onLearningKeyDown: (Int) -> Boolean = { false },
) {
    private var bindings = initialBindings
    private val acceptedKeyDowns = mutableSetOf<Int>()

    fun onKeyEvent(event: KeyEvent): Boolean =
        onKeyEvent(event.keyCode, event.action, event.repeatCount)

    @Synchronized
    internal fun onKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ): Boolean {
        if (
            action == KeyEvent.ACTION_DOWN &&
            repeatCount == 0 &&
            onLearningKeyDown(keyCode)
        ) {
            return true
        }
        val command = bindings.commands[keyCode]
        if (command == null) return false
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
                    if (command == VehicleInputCommand.VOICE_ASSISTANT) {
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

    @Synchronized
    fun updateBindings(next: AndroidVehicleKeyBindings) {
        if (next == bindings) return
        acceptedKeyDowns.clear()
        bindings = next
    }
}
