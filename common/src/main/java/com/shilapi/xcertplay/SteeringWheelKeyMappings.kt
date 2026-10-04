package com.shilapi.xcertplay

import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject

internal enum class SteeringWheelCommand {
    PREVIOUS_TRACK,
    NEXT_TRACK,
    PLAY_PAUSE,
    SIRI,
}

internal class SteeringWheelKeyMappings private constructor(
    val bindings: Map<Int, SteeringWheelCommand>,
) {
    override fun equals(other: Any?): Boolean =
        other is SteeringWheelKeyMappings && bindings == other.bindings

    override fun hashCode(): Int = bindings.hashCode()

    override fun toString(): String = "SteeringWheelKeyMappings(bindings=$bindings)"

    fun handles(keyCode: Int): Boolean = bindings.containsKey(keyCode)

    fun commandFor(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ): SteeringWheelCommand? {
        if (action != KeyEvent.ACTION_DOWN || repeatCount != 0) return null
        return bindings[keyCode]
    }

    fun keyCodesFor(command: SteeringWheelCommand): List<Int> =
        bindings.entries
            .filter { it.value == command }
            .map(Map.Entry<Int, SteeringWheelCommand>::key)
            .sorted()

    fun withKeyCodes(
        command: SteeringWheelCommand,
        keyCodes: Collection<Int>,
    ): SteeringWheelKeyMappings {
        val updated = bindings
            .filterValues { it != command }
            .toMutableMap()
        keyCodes.asSequence()
            .filter(::isValidKeyCode)
            .distinct()
            .forEach { updated[it] = command }
        return from(updated)
    }

    companion object {
        const val MIN_KEY_CODE = 1
        const val MAX_KEY_CODE = 1_000

        val DEFAULT: SteeringWheelKeyMappings = from(
            mapOf(
                KeyEvent.KEYCODE_MEDIA_REWIND to SteeringWheelCommand.PREVIOUS_TRACK,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to SteeringWheelCommand.PREVIOUS_TRACK,
                KeyEvent.KEYCODE_MEDIA_NEXT to SteeringWheelCommand.NEXT_TRACK,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to SteeringWheelCommand.PLAY_PAUSE,
                KeyEvent.KEYCODE_VOICE_ASSIST to SteeringWheelCommand.SIRI,
                KeyEvent.KEYCODE_ASSIST to SteeringWheelCommand.SIRI,
            ),
        )

        val commonKeyCodes: List<Int> = listOf(
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_CALL,
            KeyEvent.KEYCODE_ENDCALL,
            KeyEvent.KEYCODE_BUTTON_MODE,
        ).distinct()

        fun from(bindings: Map<Int, SteeringWheelCommand>): SteeringWheelKeyMappings =
            SteeringWheelKeyMappings(
                bindings
                    .filterKeys(::isValidKeyCode)
                    .toSortedMap(),
            )

        fun isValidKeyCode(keyCode: Int): Boolean =
            keyCode in MIN_KEY_CODE..MAX_KEY_CODE
    }
}

internal object SteeringWheelKeyMappingsCodec {
    private const val VERSION = 1
    private const val KEY_VERSION = "version"
    private const val KEY_BINDINGS = "bindings"
    private const val KEY_CODE = "keyCode"
    private const val KEY_COMMAND = "command"

    fun encode(mappings: SteeringWheelKeyMappings): String {
        val bindings = JSONArray()
        mappings.bindings.forEach { (keyCode, command) ->
            bindings.put(
                JSONObject()
                    .put(KEY_CODE, keyCode)
                    .put(KEY_COMMAND, command.name),
            )
        }
        return JSONObject()
            .put(KEY_VERSION, VERSION)
            .put(KEY_BINDINGS, bindings)
            .toString()
    }

    fun decode(value: String): SteeringWheelKeyMappings? = runCatching {
        val root = JSONObject(value)
        require(root.getInt(KEY_VERSION) == VERSION)
        val encodedBindings = root.getJSONArray(KEY_BINDINGS)
        val bindings = linkedMapOf<Int, SteeringWheelCommand>()
        for (index in 0 until encodedBindings.length()) {
            val entry = encodedBindings.getJSONObject(index)
            val keyCode = entry.getInt(KEY_CODE)
            val command = runCatching {
                SteeringWheelCommand.valueOf(entry.getString(KEY_COMMAND))
            }.getOrNull() ?: continue
            if (SteeringWheelKeyMappings.isValidKeyCode(keyCode)) {
                bindings[keyCode] = command
            }
        }
        SteeringWheelKeyMappings.from(bindings)
    }.getOrNull()
}
