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
    fun monoDownmixRoundTripsAndInheritsTheProfileDefault() {
        assertEquals(true, AudioOutputSettingsCodec.decode(emptyMap<String, Any>(), defaults.copy(downmixToMono = true)).downmixToMono)
        assertEquals(false, AudioOutputSettingsCodec.decode(emptyMap<String, Any>(), defaults).downmixToMono)
        val enabled = defaults.copy(downmixToMono = true)
        val encoded = AudioOutputSettingsCodec.encode(enabled)
        assertTrue(AudioOutputSettingsCodec.schema.accepts(encoded))
        assertEquals(enabled, AudioOutputSettingsCodec.decode(encoded, defaults))
        assertEquals(
            false,
            AudioOutputSettingsCodec.decode(mapOf("downmixToMono" to false), enabled).downmixToMono,
        )
        assertFalse(AudioOutputSettingsCodec.schema.accepts(mapOf("downmixToMono" to "true")))
    }

    @Test
    fun downmixChangeNeedsANewOutputTrackButChannelOnlyChangeDoesNot() {
        assertTrue(defaults.hasSameOutputFormat(defaults.copy(navigation = defaults.navigation.copy(requestFocus = false))))
        assertFalse(defaults.hasSameOutputFormat(defaults.copy(downmixToMono = true)))
        assertFalse(defaults.hasSameOutputFormat(defaults.with(com.geekplay.vehicle.audio.AudioOutputRole.MEDIA, 5)))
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
