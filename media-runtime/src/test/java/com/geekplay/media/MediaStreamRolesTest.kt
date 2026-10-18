package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaStreamRolesTest {
    @Test
    fun semanticMetadataMapsWithoutProtocolWireKnowledge() {
        assertEquals(VideoStreamRole.PRIMARY, MetadataMediaStreamRoles.videoRole(7))
        assertEquals(
            AudioStreamRole.MAIN_MEDIA,
            MetadataMediaStreamRoles.audioRole(101, media("media")),
        )
        assertEquals(
            AudioStreamRole.NAVIGATION,
            MetadataMediaStreamRoles.audioRole(7, media("tts")),
        )
        assertEquals(
            AudioStreamRole.PHONE,
            MetadataMediaStreamRoles.audioRole(7, media("telephony")),
        )
    }

    private fun media(audioType: String) =
        AudioFormat(
            codec = AudioCodecKind.LPCM,
            sampleRate = 48_000,
            channels = 2,
            payloadType = 96,
            audioType = audioType,
        )
}
