package com.shilapi.xcertplay.androidlink

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WiredIccoaMediaTest {
    @Test
    fun rtpParserHandlesCsrcExtensionAndPadding() {
        val packet = byteArrayOf(
            0xb1.toByte(),
            0xa1.toByte(),
            0x12,
            0x34,
            0x01,
            0x02,
            0x03,
            0x04,
            0x05,
            0x06,
            0x07,
            0x08,
            0x10,
            0x11,
            0x12,
            0x13,
            0xbe.toByte(),
            0xde.toByte(),
            0x00,
            0x01,
            0x21,
            0x22,
            0x23,
            0x24,
            0x31,
            0x32,
            0x00,
            0x02,
        )

        val parsed = RtpPacketParser.parse(packet)

        assertEquals(0x1234, parsed.sequenceNumber)
        assertEquals(0x01020304L, parsed.timestamp)
        assertEquals(33, parsed.payloadType)
        assertTrue(parsed.marker)
        assertArrayEquals(byteArrayOf(0x31, 0x32), parsed.payload)
    }

    @Test
    fun rtpParserRejectsTruncatedExtension() {
        val packet = ByteArray(16)
        packet[0] = 0x90.toByte()
        packet[2] = 1
        packet[14] = 0
        packet[15] = 2

        assertThrows(IOException::class.java) {
            RtpPacketParser.parse(packet)
        }
    }

    @Test
    fun spsParserReadsCroppedDimensions() {
        val sps = buildBaselineSps(widthInMacroblocks = 80, heightInMapUnits = 45)
        val accessUnit = byteArrayOf(0, 0, 0, 1, 0x67) + sps

        assertEquals(1280 to 720, H264SpsParser.dimensions(accessUnit))
    }

    @Test
    fun transportStreamDemuxesH264AndAac() {
        val listener = RecordingProjectionListener()
        val demuxer = MpegTsDemuxer(listener)
        val sps = byteArrayOf(0, 0, 0, 1, 0x67) +
            buildBaselineSps(widthInMacroblocks = 80, heightInMapUnits = 45)
        val videoAccessUnit = sps + byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
        val nextVideoAccessUnit = byteArrayOf(0, 0, 0, 1, 0x41, 0x33)
        val aacFrame = adtsFrame(byteArrayOf(1, 2, 3, 4))
        val pat = patSection()

        demuxer.consume(tsPacket(PAT_PID, true, 0, byteArrayOf(0) + pat.copyOfRange(0, 5)))
        demuxer.consume(tsPacket(PAT_PID, false, 1, pat.copyOfRange(5, pat.size)))
        demuxer.consume(tsPacket(PMT_PID, true, 0, byteArrayOf(0) + pmtSection()))
        demuxer.consume(tsPacket(VIDEO_PID, true, 0, pes(0xe0, videoAccessUnit, unbounded = true)))
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 1, pes(0xe0, nextVideoAccessUnit, unbounded = true)),
        )
        demuxer.consume(tsPacket(AUDIO_PID, true, 0, pes(0xc0, aacFrame)))

        assertEquals(Triple("video/avc", 1280, 720), listener.videoFormat)
        assertEquals(1, listener.videoData.size)
        assertArrayEquals(videoAccessUnit, listener.videoData.single())
        assertEquals(Triple("audio/mp4a-latm", 48_000, 2), listener.audioFormat)
        assertEquals(1, listener.audioData.size)
        assertEquals(16, listener.audioData.single().first)
        assertArrayEquals(aacFrame, listener.audioData.single().second)
    }

    @Test
    fun transportStreamRejectsPartialPackets() {
        assertThrows(IOException::class.java) {
            MpegTsDemuxer(RecordingProjectionListener()).consume(ByteArray(187))
        }
    }

    @Test
    fun transportStreamRejectsMalformedPes() {
        val demuxer = MpegTsDemuxer(RecordingProjectionListener())
        demuxer.consume(tsPacket(PAT_PID, true, 0, byteArrayOf(0) + patSection()))
        demuxer.consume(tsPacket(PMT_PID, true, 0, byteArrayOf(0) + pmtSection()))
        demuxer.consume(tsPacket(VIDEO_PID, true, 0, byteArrayOf(1, 2, 3, 4)))

        assertThrows(IOException::class.java) {
            demuxer.consume(
                tsPacket(
                    VIDEO_PID,
                    true,
                    1,
                    pes(0xe0, byteArrayOf(0, 0, 1, 0x41), unbounded = true),
                ),
            )
        }
    }

    @Test
    fun adaptationOnlyDiscontinuityDropsPartialPesBeforeNextPayload() {
        val listener = RecordingProjectionListener()
        val demuxer = MpegTsDemuxer(listener)
        val videoAccessUnit = byteArrayOf(0, 0, 0, 1, 0x67) +
            buildBaselineSps(widthInMacroblocks = 80, heightInMapUnits = 45) +
            byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
        val nextVideoAccessUnit = byteArrayOf(0, 0, 0, 1, 0x41, 0x33)

        demuxer.consume(tsPacket(PAT_PID, true, 0, byteArrayOf(0) + patSection()))
        demuxer.consume(tsPacket(PMT_PID, true, 0, byteArrayOf(0) + pmtSection()))
        demuxer.consume(tsPacket(VIDEO_PID, true, 0, byteArrayOf(1, 2, 3, 4)))
        demuxer.consume(adaptationOnlyDiscontinuityPacket(VIDEO_PID, counter = 0))
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 1, pes(0xe0, videoAccessUnit, unbounded = true)),
        )
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 2, pes(0xe0, nextVideoAccessUnit, unbounded = true)),
        )

        assertEquals(Triple("video/avc", 1280, 720), listener.videoFormat)
        assertEquals(1, listener.videoData.size)
        assertArrayEquals(videoAccessUnit, listener.videoData.single())
    }

    @Test
    fun discontinuityIgnoresPsiContinuationUntilNextPayloadStart() {
        val demuxer = MpegTsDemuxer(RecordingProjectionListener())
        val pat = patSection()

        demuxer.consume(tsPacket(PAT_PID, true, 0, byteArrayOf(0) + pat.copyOfRange(0, 10)))
        demuxer.signalDiscontinuity()
        demuxer.consume(tsPacket(PAT_PID, false, 1, pat.copyOfRange(10, pat.size)))

        val pmtPid = MpegTsDemuxer::class.java
            .getDeclaredField("pmtPid")
            .apply { isAccessible = true }
            .get(demuxer)
        assertNull(pmtPid)
    }

    @Test
    fun discontinuityDropsDependentVideoUntilNextIdr() {
        val listener = RecordingProjectionListener()
        val demuxer = MpegTsDemuxer(listener)
        val initialIdr = byteArrayOf(0, 0, 0, 1, 0x67) +
            buildBaselineSps(widthInMacroblocks = 80, heightInMapUnits = 45) +
            byteArrayOf(0, 0, 0, 1, 0x65, 0x11)
        val dependentFrame = byteArrayOf(0, 0, 0, 1, 0x41, 0x22)
        val recoveryIdr = byteArrayOf(0, 0, 0, 1, 0x65, 0x33)

        demuxer.consume(tsPacket(PAT_PID, true, 0, byteArrayOf(0) + patSection()))
        demuxer.consume(tsPacket(PMT_PID, true, 0, byteArrayOf(0) + pmtSection()))
        demuxer.consume(tsPacket(VIDEO_PID, true, 0, pes(0xe0, initialIdr, unbounded = true)))
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 1, pes(0xe0, dependentFrame, unbounded = true)),
        )
        listener.videoData.clear()

        demuxer.signalDiscontinuity()
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 2, pes(0xe0, dependentFrame, unbounded = true)),
        )
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 3, pes(0xe0, recoveryIdr, unbounded = true)),
        )
        demuxer.consume(
            tsPacket(VIDEO_PID, true, 4, pes(0xe0, dependentFrame, unbounded = true)),
        )

        assertEquals(1, listener.videoData.size)
        assertArrayEquals(recoveryIdr, listener.videoData.single())
    }

    @Test
    fun tcpReceiverDecodesLengthPrefixedRtpStream() {
        val listener = RecordingProjectionListener(expectedMediaCallbacks = 2)
        val failure = AtomicReference<Throwable>()
        val connected = CountDownLatch(1)
        val rtpPackets = AtomicInteger(0)
        val transportStreamPayloads = AtomicInteger(0)
        val receiver = WiredIccoaMediaReceiver(
            port = 0,
            listener = listener,
            onFailure = failure::set,
            onConnected = connected::countDown,
            onRtpPacket = { rtpPackets.incrementAndGet() },
            onTransportStreamPayload = { transportStreamPayloads.incrementAndGet() },
        )
        receiver.start()
        val videoAccessUnit = byteArrayOf(0, 0, 0, 1, 0x67) +
            buildBaselineSps(widthInMacroblocks = 80, heightInMapUnits = 45) +
            byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
        val nextVideoAccessUnit = byteArrayOf(0, 0, 0, 1, 0x41, 0x33)
        val transportStream =
            tsPacket(PAT_PID, true, 0, byteArrayOf(0) + patSection()) +
                tsPacket(PMT_PID, true, 0, byteArrayOf(0) + pmtSection()) +
                tsPacket(
                    VIDEO_PID,
                    true,
                    0,
                    pes(0xe0, videoAccessUnit, unbounded = true),
                ) +
                tsPacket(
                    VIDEO_PID,
                    true,
                    1,
                    pes(0xe0, nextVideoAccessUnit, unbounded = true),
                ) +
                tsPacket(AUDIO_PID, true, 0, pes(0xc0, adtsFrame(byteArrayOf(1, 2, 3, 4))))
        val rtp = rtpPacket(sequenceNumber = 7, payload = transportStream)

        val socket = Socket()
        socket.connect(InetSocketAddress(loopback(), receiver.localPort), 500)
        socket.getOutputStream().apply {
            write(rtp.size ushr 8)
            write(rtp.size and 0xff)
            write(rtp)
            flush()
        }
        assertTrue(connected.await(2, TimeUnit.SECONDS))
        assertTrue(listener.mediaCallbacks.await(2, TimeUnit.SECONDS))

        receiver.close()
        socket.close()
        assertNull(failure.get())
        assertEquals(1, rtpPackets.get())
        assertEquals(1, transportStreamPayloads.get())
        assertEquals(Triple("video/avc", 1280, 720), listener.videoFormat)
        assertArrayEquals(videoAccessUnit, listener.videoData.single())
        assertEquals(Triple("audio/mp4a-latm", 48_000, 2), listener.audioFormat)
        assertArrayEquals(
            adtsFrame(byteArrayOf(1, 2, 3, 4)),
            listener.audioData.single().second,
        )
    }

    private fun rtpPacket(sequenceNumber: Int, payload: ByteArray): ByteArray =
        byteArrayOf(
            0x80.toByte(),
            0xa1.toByte(),
            (sequenceNumber ushr 8).toByte(),
            sequenceNumber.toByte(),
            0x00,
            0x00,
            0x00,
            0x01,
            0x01,
            0x02,
            0x03,
            0x04,
        ) + payload

    private fun patSection(): ByteArray = byteArrayOf(
        0x00,
        0xb0.toByte(),
        0x0d,
        0x00,
        0x01,
        0xc1.toByte(),
        0x00,
        0x00,
        0x00,
        0x01,
        0xe1.toByte(),
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
    )

    private fun pmtSection(): ByteArray = byteArrayOf(
        0x02,
        0xb0.toByte(),
        0x17,
        0x00,
        0x01,
        0xc1.toByte(),
        0x00,
        0x00,
        0xe1.toByte(),
        0x01,
        0xf0.toByte(),
        0x00,
        0x1b,
        0xe1.toByte(),
        0x01,
        0xf0.toByte(),
        0x00,
        0x0f,
        0xe1.toByte(),
        0x02,
        0xf0.toByte(),
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
    )

    private fun pes(streamId: Int, payload: ByteArray, unbounded: Boolean = false): ByteArray {
        val declaredLength = if (unbounded) 0 else payload.size + 3
        return byteArrayOf(
            0x00,
            0x00,
            0x01,
            streamId.toByte(),
            (declaredLength ushr 8).toByte(),
            declaredLength.toByte(),
            0x80.toByte(),
            0x00,
            0x00,
        ) + payload
    }

    private fun tsPacket(pid: Int, payloadStart: Boolean, counter: Int, payload: ByteArray): ByteArray {
        require(payload.size <= 183)
        val packet = ByteArray(TS_PACKET_SIZE) { 0xff.toByte() }
        packet[0] = 0x47
        packet[1] = ((pid ushr 8) or if (payloadStart) 0x40 else 0).toByte()
        packet[2] = pid.toByte()
        packet[3] = (0x30 or counter).toByte()
        val adaptationLength = 183 - payload.size
        packet[4] = adaptationLength.toByte()
        if (adaptationLength > 0) packet[5] = 0
        val payloadOffset = 5 + adaptationLength
        System.arraycopy(payload, 0, packet, payloadOffset, payload.size)
        return packet
    }

    private fun adaptationOnlyDiscontinuityPacket(pid: Int, counter: Int): ByteArray {
        val packet = ByteArray(TS_PACKET_SIZE) { 0xff.toByte() }
        packet[0] = 0x47
        packet[1] = (pid ushr 8).toByte()
        packet[2] = pid.toByte()
        packet[3] = (0x20 or counter).toByte()
        packet[4] = 183.toByte()
        packet[5] = 0x80.toByte()
        return packet
    }

    private fun adtsFrame(payload: ByteArray): ByteArray {
        val frameLength = 7 + payload.size
        return byteArrayOf(
            0xff.toByte(),
            0xf1.toByte(),
            0x4c,
            (0x80 or (frameLength ushr 11)).toByte(),
            (frameLength ushr 3).toByte(),
            (((frameLength and 0x07) shl 5) or 0x1f).toByte(),
            0xfc.toByte(),
        ) + payload
    }

    private fun buildBaselineSps(widthInMacroblocks: Int, heightInMapUnits: Int): ByteArray {
        val bits = MutableList<Int>(0) { 0 }
        fun fixed(value: Int, count: Int) {
            for (shift in count - 1 downTo 0) bits += value ushr shift and 1
        }
        fun unsignedExpGolomb(value: Int) {
            val encoded = value + 1
            val bitCount = 32 - Integer.numberOfLeadingZeros(encoded)
            repeat(bitCount - 1) { bits += 0 }
            fixed(encoded, bitCount)
        }

        fixed(66, 8)
        fixed(0, 8)
        fixed(31, 8)
        unsignedExpGolomb(0)
        unsignedExpGolomb(0)
        unsignedExpGolomb(0)
        unsignedExpGolomb(0)
        unsignedExpGolomb(1)
        fixed(0, 1)
        unsignedExpGolomb(widthInMacroblocks - 1)
        unsignedExpGolomb(heightInMapUnits - 1)
        fixed(1, 1)
        fixed(1, 1)
        fixed(0, 1)
        fixed(0, 1)
        fixed(1, 1)
        while (bits.size % 8 != 0) bits += 0
        return ByteArray(bits.size / 8) { byteIndex ->
            var value = 0
            repeat(8) { bitIndex ->
                value = value shl 1 or bits[byteIndex * 8 + bitIndex]
            }
            value.toByte()
        }
    }

    private class RecordingProjectionListener(
        expectedMediaCallbacks: Int = 0,
    ) : AndroidLinkProjectionListener {
        val mediaCallbacks = CountDownLatch(expectedMediaCallbacks)
        var videoFormat: Triple<String, Int, Int>? = null
        var audioFormat: Triple<String, Int, Int>? = null
        val videoData = mutableListOf<ByteArray>()
        val audioData = mutableListOf<Pair<Int, ByteArray>>()

        override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
            videoFormat = Triple(mimeType, width, height)
        }

        override fun onVideoData(data: ByteArray) {
            videoData += data
            mediaCallbacks.countDown()
        }

        override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) {
            audioFormat = Triple(mimeType, sampleRate, channelCount)
        }

        override fun onAudioData(audioType: Int, data: ByteArray) {
            audioData += audioType to data
            mediaCallbacks.countDown()
        }

        override fun onProjectionStopped() = Unit
    }

    private fun loopback(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    companion object {
        private const val TS_PACKET_SIZE = 188
        private const val PAT_PID = 0
        private const val PMT_PID = 0x100
        private const val VIDEO_PID = 0x101
        private const val AUDIO_PID = 0x102
    }
}
