package com.geekplay.configuration

import com.geekplay.vehicle.audio.AudioOutputRole
import com.geekplay.vehicle.audio.AudioOutputRoute
import com.geekplay.vehicle.audio.AudioOutputSettings
import com.geekplay.vehicle.audio.MIN_AUDIO_OUTPUT_CHANNEL
import com.geekplay.vehicle.audio.MAX_AUDIO_OUTPUT_CHANNEL

object AudioOutputSettingsCodec {
    private val channel = SettingsSchema.IntegerValue(MIN_AUDIO_OUTPUT_CHANNEL, MAX_AUDIO_OUTPUT_CHANNEL)
    private val route = SettingsSchema.ObjectValue(mapOf("channel" to channel, "requestFocus" to SettingsSchema.BooleanValue))
    val schema = SettingsSchema.ObjectValue(mapOf(
        "media" to SettingsSchema.ObjectValue(mapOf("channel" to channel)),
        "navigation" to route, "assistant" to route, "phone" to route,
        "downmixToMono" to SettingsSchema.BooleanValue,
    ))

    fun decode(values: Map<String, *>, defaults: AudioOutputSettings): AudioOutputSettings {
        val accepted = schema.compatibleValues(values)
        fun fields(role: String) = accepted[role] as? Map<*, *>
        fun speech(role: String, fallback: AudioOutputRoute): AudioOutputRoute {
            val fields = fields(role) ?: return fallback
            // An explicit route without a channel selects normal Android routing.
            return AudioOutputRoute(
                channel = (fields["channel"] as? Number)?.toInt(),
                requestFocus = fields["requestFocus"] as? Boolean ?: fallback.requestFocus,
            )
        }
        val media = fields("media")
        return AudioOutputSettings(
            media = if (media == null) defaults.media else (media["channel"] as? Number)?.toInt(),
            navigation = speech("navigation", defaults.navigation),
            assistant = speech("assistant", defaults.assistant),
            phone = speech("phone", defaults.phone),
            downmixToMono = accepted["downmixToMono"] as? Boolean ?: defaults.downmixToMono,
        )
    }

    fun encode(value: AudioOutputSettings): Map<String, Any> = buildMap {
        AudioOutputRole.entries.forEach { role ->
            put(role.name.lowercase(java.util.Locale.ROOT), buildMap<String, Any> {
                value[role]?.let { put("channel", it) }
                if (role != AudioOutputRole.MEDIA) put("requestFocus", value.requestsFocus(role))
            })
        }
        put("downmixToMono", value.downmixToMono)
    }
}
