package com.geekplay.media

import com.geekplay.media.AudioFormat

enum class VideoStreamRole {
    PRIMARY,
    SECONDARY,
    OTHER,
}

enum class AudioStreamRole {
    MAIN_MEDIA,
    NAVIGATION,
    PHONE,
    ASSISTANT,
    OTHER,
}

/**
 * Protocol boundary for mapping wire stream identities onto media semantics.
 *
 * Android media output consumes roles only. Protocol-specific stream numbers stay in a resolver
 * supplied by the owning protocol vertical.
 */
interface MediaStreamRoleResolver {
    fun videoRole(streamId: Int): VideoStreamRole
    fun audioRole(streamId: Int, format: AudioFormat?): AudioStreamRole
}

object MetadataMediaStreamRoles : MediaStreamRoleResolver {
    override fun videoRole(streamId: Int): VideoStreamRole = VideoStreamRole.PRIMARY

    override fun audioRole(streamId: Int, format: AudioFormat?): AudioStreamRole =
        audioRoleFromMetadata(format)
}

fun audioRoleFromMetadata(format: AudioFormat?): AudioStreamRole =
    when (format?.audioType?.lowercase()) {
        "media" -> AudioStreamRole.MAIN_MEDIA
        "navigation", "alert", "tts" -> AudioStreamRole.NAVIGATION
        "telephony" -> AudioStreamRole.PHONE
        "speechrecognition" -> AudioStreamRole.ASSISTANT
        else -> AudioStreamRole.OTHER
    }
