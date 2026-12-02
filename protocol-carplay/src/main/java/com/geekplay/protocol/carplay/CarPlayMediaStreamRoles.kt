package com.geekplay.protocol.carplay

import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioStreamRole
import com.geekplay.media.MediaStreamRoleResolver
import com.geekplay.media.VideoStreamRole
import com.geekplay.media.audioRoleFromMetadata

/**
 * CarPlay owns its wire stream IDs and compiles them to protocol-neutral media roles.
 */
object CarPlayMediaStreamRoles : MediaStreamRoleResolver {
    override fun videoRole(streamId: Int): VideoStreamRole =
        when (streamId) {
            110 -> VideoStreamRole.PRIMARY
            111 -> VideoStreamRole.SECONDARY
            else -> VideoStreamRole.OTHER
        }

    override fun audioRole(streamId: Int, format: AudioFormat?): AudioStreamRole =
        when (val role = audioRoleFromMetadata(format)) {
            AudioStreamRole.PHONE, AudioStreamRole.ASSISTANT -> role
            else -> when (streamId) {
                100, 102 -> AudioStreamRole.MAIN_MEDIA
                101 -> AudioStreamRole.NAVIGATION
                else -> role
            }
        }
}
