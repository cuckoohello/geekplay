package com.geekplay.vehicle.audio

const val MIN_AUDIO_OUTPUT_CHANNEL = 0
const val MAX_AUDIO_OUTPUT_CHANNEL = 19

enum class AudioOutputRole { MEDIA, NAVIGATION, ASSISTANT, PHONE }

data class AudioOutputRoute(val channel: Int? = null, val requestFocus: Boolean = false) {
    init { require(channel == null || channel in MIN_AUDIO_OUTPUT_CHANNEL..MAX_AUDIO_OUTPUT_CHANNEL) }
}

/** One public configuration. Null channels retain Android routing; focus does not depend on a channel override. */
data class AudioOutputSettings(
    val media: Int? = null,
    val navigation: AudioOutputRoute = AudioOutputRoute(requestFocus = true),
    val assistant: AudioOutputRoute = AudioOutputRoute(),
    val phone: AudioOutputRoute = AudioOutputRoute(),
    /**
     * Averages left and right into one mono track. Required on head units whose Codec output only
     * carries the left channel, so right-channel speech and media content stay audible.
     */
    val downmixToMono: Boolean = false,
) {
    init { require(media == null || media in MIN_AUDIO_OUTPUT_CHANNEL..MAX_AUDIO_OUTPUT_CHANNEL) }

    operator fun get(role: AudioOutputRole): Int? = when (role) {
        AudioOutputRole.MEDIA -> media
        AudioOutputRole.NAVIGATION -> navigation.channel
        AudioOutputRole.ASSISTANT -> assistant.channel
        AudioOutputRole.PHONE -> phone.channel
    }

    fun requestsFocus(role: AudioOutputRole): Boolean = when (role) {
        AudioOutputRole.MEDIA -> false
        AudioOutputRole.NAVIGATION -> navigation.requestFocus
        AudioOutputRole.ASSISTANT -> assistant.requestFocus
        AudioOutputRole.PHONE -> phone.requestFocus
    }

    fun with(role: AudioOutputRole, channel: Int): AudioOutputSettings = when (role) {
        AudioOutputRole.MEDIA -> copy(media = channel)
        AudioOutputRole.NAVIGATION -> copy(navigation = navigation.copy(channel = channel))
        AudioOutputRole.ASSISTANT -> copy(assistant = assistant.copy(channel = channel))
        AudioOutputRole.PHONE -> copy(phone = phone.copy(channel = channel))
    }

    fun withFocus(role: AudioOutputRole, enabled: Boolean): AudioOutputSettings = when (role) {
        AudioOutputRole.MEDIA -> error("Media focus is not a configurable speech role")
        AudioOutputRole.NAVIGATION -> copy(navigation = navigation.copy(requestFocus = enabled))
        AudioOutputRole.ASSISTANT -> copy(assistant = assistant.copy(requestFocus = enabled))
        AudioOutputRole.PHONE -> copy(phone = phone.copy(requestFocus = enabled))
    }

    fun hasSameChannels(other: AudioOutputSettings): Boolean = AudioOutputRole.entries.all { this[it] == other[it] }

    /** Mono downmix changes the AudioTrack format, so it needs the same restart as a channel change. */
    fun hasSameOutputFormat(other: AudioOutputSettings): Boolean =
        hasSameChannels(other) && downmixToMono == other.downmixToMono
}
