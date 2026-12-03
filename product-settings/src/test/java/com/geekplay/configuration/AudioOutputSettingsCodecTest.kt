package com.geekplay.configuration

import com.geekplay.vehicle.audio.AudioOutputRole
import com.geekplay.vehicle.audio.AudioOutputRoute
import com.geekplay.vehicle.audio.AudioOutputSettings
import org.junit.Assert.*
import org.junit.Test

class AudioOutputSettingsCodecTest {
    private val defaults = AudioOutputSettings(
        media = 3,
        navigation = AudioOutputRoute(10, true),
        assistant = AudioOutputRoute(9, true),
        phone = AudioOutputRoute(6, true),
    )

    @Test
    fun emptySettingsUseProfileDefaultsButExplicitSystemRoutesRoundTrip() {
        assertEquals(defaults, AudioOutputSettingsCodec.decode(emptyMap<String, Any>(), defaults))
        val system = AudioOutputSettings()
        assertEquals(system, AudioOutputSettingsCodec.decode(AudioOutputSettingsCodec.encode(system), defaults))
    }

    @Test
    fun userChannelsAndFocusChoicesOverrideProfileDefaultsIndependently() {
        for (role in AudioOutputRole.entries) {
            for (channel in 0..19) {
                val changed = defaults.with(role, channel).let {
                    if (role == AudioOutputRole.MEDIA) it else it.withFocus(role, false)
                }
                val encoded = AudioOutputSettingsCodec.encode(changed)
                assertTrue(AudioOutputSettingsCodec.schema.accepts(encoded))
                assertEquals(changed, AudioOutputSettingsCodec.decode(encoded, defaults))
            }
        }
    }

    @Test
    fun schemaRejectsUnsupportedChannelsAndSpeechFocusOnMedia() {
        for (invalid in listOf(-1, 20, 21, 1.5, "10")) {
            for (role in listOf("media", "navigation", "assistant", "phone")) {
                assertFalse(AudioOutputSettingsCodec.schema.accepts(mapOf(role to mapOf("channel" to invalid))))
            }
        }
        assertFalse(AudioOutputSettingsCodec.schema.accepts(mapOf("media" to mapOf("requestFocus" to true))))
        assertThrows(IllegalArgumentException::class.java) { AudioOutputRoute(20) }
        assertThrows(IllegalArgumentException::class.java) { AudioOutputSettings(media = 20) }
    }
}
