package com.geekplay.vehicle.audio

enum class AudioOutputRole { MEDIA, NAVIGATION, ASSISTANT, PHONE }

/** User-selected Android streams; null preserves the vehicle or platform route. */
data class AudioOutputChannels(
    val media: Int? = null,
    val navigation: Int? = null,
    val assistant: Int? = null,
    val phone: Int? = null,
) {
    init {
        require(listOf(media, navigation, assistant, phone).all { it == null || it in 1..20 })
    }

    operator fun get(role: AudioOutputRole): Int? = when (role) {
        AudioOutputRole.MEDIA -> media
        AudioOutputRole.NAVIGATION -> navigation
        AudioOutputRole.ASSISTANT -> assistant
        AudioOutputRole.PHONE -> phone
    }

    fun with(role: AudioOutputRole, channel: Int): AudioOutputChannels = when (role) {
        AudioOutputRole.MEDIA -> copy(media = channel)
        AudioOutputRole.NAVIGATION -> copy(navigation = channel)
        AudioOutputRole.ASSISTANT -> copy(assistant = channel)
        AudioOutputRole.PHONE -> copy(phone = channel)
    }
}
