package com.geekplay.protocol.carplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioStreamRole
import com.geekplay.media.VideoStreamRole
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayMediaStreamRolesTest {
    @Test
    fun wireIdsAreCompiledInsideTheCarPlayVertical() {
        assertEquals(VideoStreamRole.PRIMARY, CarPlayMediaStreamRoles.videoRole(110))
        assertEquals(VideoStreamRole.SECONDARY, CarPlayMediaStreamRoles.videoRole(111))
        assertEquals(AudioStreamRole.MAIN_MEDIA, CarPlayMediaStreamRoles.audioRole(100, media()))
        assertEquals(AudioStreamRole.NAVIGATION, CarPlayMediaStreamRoles.audioRole(101, media()))
        assertEquals(AudioStreamRole.MAIN_MEDIA, CarPlayMediaStreamRoles.audioRole(102, media()))
    }

    @Test
    fun speechOnPrimaryAudioIdsIsNotTreatedAsMusic() {
        assertEquals(AudioStreamRole.PHONE, CarPlayMediaStreamRoles.audioRole(100, media().copy(audioType = "telephony")))
        assertEquals(AudioStreamRole.ASSISTANT, CarPlayMediaStreamRoles.audioRole(102, media().copy(audioType = "speechrecognition")))
    }

    private fun media() =
        AudioFormat(
            codec = AudioCodecKind.LPCM,
            sampleRate = 48_000,
            channels = 2,
            payloadType = 96,
            audioType = "media",
        )
}
