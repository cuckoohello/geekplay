package com.shilapi.xcertplay.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CarLifeMicrophoneTest {
    @Test
    fun pcmUsesOfficialVrMicrophoneServiceAndTimestamp() {
        val pcm = byteArrayOf(1, 2, 3, 4)

        val frame = carLifeMicrophoneFrame(pcm, timestamp = 0x12345678)

        assertEquals(CarLifeChannel.VOICE_RECOGNITION, frame.channel)
        assertEquals(CarLifeService.VR_MIC_DATA, frame.serviceType)
        assertEquals(0x12345678, frame.timestamp)
        assertArrayEquals(pcm, frame.payload)
    }
}
