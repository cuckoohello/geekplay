package com.geekplay.airplay

import com.geekplay.media.AudioCodecKind
import com.geekplay.media.AudioFormat
import com.geekplay.media.AudioPayload
import com.geekplay.media.AudioPayloadPool
import com.geekplay.media.MediaSink
import com.geekplay.media.MicrophoneConfig
import com.geekplay.media.MicrophoneCounters
import com.geekplay.media.VideoCodec

import java.net.InetAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class MicrophonePacketizerTest {
    @Test
    fun defaultPcmPacketsFitTheLinkWithoutChangingExplicitPhoneSizing() {
        for ((rate, channels, expected) in listOf(Triple(48_000, 1, 10), Triple(24_000, 1, 20),
            Triple(16_000, 1, 20), Triple(48_000, 2, 5))) {
            val millis = MicrophonePacketizer.pcmFrameMillis(rate, channels)
            assertEquals(expected, millis)
            val pcm = ByteArray(rate * millis / 1000 * channels * 2)
            val packet = MicrophonePacketizer.sealPacket(ByteArray(32), 100, MicrophoneCounters(), pcm, rate * millis / 1000)
            assertTrue(packet.size + 40 + 8 <= 1500)
        }
        assertEquals(20, MicrophonePacketizer.pcmFrameMillis(48_000, 1, 960))
        assertEquals(1, MicrophonePacketizer.pcmFrameMillis(48_000, 1, 1))
        val exact = MicrophoneConfig("speechRecognition", 48_000, 1, 100, 11,
            InetAddress.getLoopbackAddress(), 9, ByteArray(32), framesPerPacket = 512)
        assertEquals(512, exact.samplesPerPacket)
        assertEquals(512, exact.rtpSamplesPerPacket)
        assertThrows(IllegalArgumentException::class.java) { MicrophonePacketizer.pcmFrameMillis(48_000, 1, Int.MAX_VALUE) }
    }

    @Test
    fun packetUsesRtpHeaderAndInputKeyAad() {
        val key = ByteArray(32) { index -> (index + 1).toByte() }
        val counters = MicrophoneCounters()
        val body = byteArrayOf(0x28, 0x01, 0x02, 0x03)

        val packet = MicrophonePacketizer.sealPacket(key, 100, counters, body, 480)

        assertEquals(0x80, packet[0].toInt() and 0xff)
        assertEquals(100, packet[1].toInt() and 0xff)
        assertEquals(0, ((packet[2].toInt() and 0xff) shl 8) or (packet[3].toInt() and 0xff))
        assertEquals(
            0,
            ((packet[4].toInt() and 0xff) shl 24) or
                ((packet[5].toInt() and 0xff) shl 16) or
                ((packet[6].toInt() and 0xff) shl 8) or
                (packet[7].toInt() and 0xff),
        )

        val sealedEnd = packet.size - MicrophonePacketizer.NONCE_LEN
        val nonce = ByteArray(12)
        packet.copyInto(nonce, 4, sealedEnd, packet.size)
        val opened = AirPlayCrypto.chachaOpen(
            key,
            nonce,
            packet.copyOfRange(MicrophonePacketizer.RTP_HEADER_LEN, sealedEnd),
            packet.copyOfRange(4, MicrophonePacketizer.RTP_HEADER_LEN),
        )

        assertArrayEquals(body, opened)
        assertEquals(1, counters.sequence)
        assertEquals(480, counters.timestamp)
        assertEquals(1L, counters.nonce)
    }

    @Test
    fun pcmIsConvertedToBigEndian() {
        assertArrayEquals(
            byteArrayOf(0x12, 0x34, 0x56, 0x78),
            MicrophonePacketizer.toWirePcm(
                byteArrayOf(0x34, 0x12, 0x78, 0x56),
            ),
        )
    }

    @Test
    fun opusCaptureStaysAt48kWhileTheRtpClockFollowsTheNegotiatedFormat() {
        fun config(clockRate: Int) = MicrophoneConfig(
            audioType = "speechRecognition",
            sampleRate = 48_000,
            channels = 1,
            payloadType = 100,
            frameMillis = 20,
            host = InetAddress.getLoopbackAddress(),
            port = 12345,
            key = ByteArray(32),
            codec = AudioCodecKind.OPUS,
            opusClockRate = clockRate,
        )

        assertEquals(960, config(16_000).samplesPerPacket)
        assertEquals(1_920, config(16_000).frameBytes)
        assertEquals(320, config(16_000).rtpSamplesPerPacket)
        assertEquals(480, config(24_000).rtpSamplesPerPacket)
        assertEquals(960, config(48_000).rtpSamplesPerPacket)
    }
}
