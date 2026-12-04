package com.geekplay.media

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class MediaCodecSupportTest {
    @Test
    fun lengthPrefixedNalUnitsBecomeOneAnnexBBuffer() {
        val first = byteArrayOf(0x40, 0x01)
        val second = byteArrayOf(0x42, 0x01, 0x02)
        val lengthPrefixed =
            byteArrayOf(0, 0, 0, first.size.toByte()) + first +
                byteArrayOf(0, 0, 0, second.size.toByte()) + second

        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + first +
                byteArrayOf(0, 0, 0, 1) + second,
            MediaCodecSupport.toAnnexB(lengthPrefixed),
        )
    }

    @Test
    fun annexBAvcParameterSetsAreDetectedAcrossMixedStartCodeLengths() {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1f)
        val pps = byteArrayOf(0x68, 0xce.toByte(), 0x06, 0xe2.toByte())
        val codecData =
            byteArrayOf(0, 0, 0, 1) + sps +
                byteArrayOf(0, 0, 1) + pps

        val (actualSps, actualPps) = MediaCodecSupport.avcParameterSets(codecData)

        assertArrayEquals(sps, actualSps)
        assertArrayEquals(pps, actualPps)
    }

    @Test
    fun fourByteAnnexBBufferIsReusedWithoutChangingNalPayloads() {
        val first = byteArrayOf(0x68, 0x01)
        val second = byteArrayOf(0x65, 0x02)
        val annexB =
            byteArrayOf(0, 0, 0, 1) + first +
                byteArrayOf(0, 0, 0, 1) + second

        val converted = MediaCodecSupport.toAnnexB(annexB)

        assertSame(annexB, converted)
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + first + byteArrayOf(0, 0, 0, 1) + second,
            converted,
        )
    }

    @Test
    fun hevcCodecSpecificDataBuildsAnnexBParameterSets() {
        val vps = byteArrayOf(0x40, 0x01)
        val sps = byteArrayOf(0x42, 0x01, 0x02)
        val pps = byteArrayOf(0x44, 0x01)
        val record = hevcRecord(
            vps,
            sps,
            pps,
        )

        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + vps +
                byteArrayOf(0, 0, 0, 1) + sps +
                byteArrayOf(0, 0, 0, 1) + pps,
            MediaCodecSupport.hevcCodecSpecificData(record),
        )
    }

    @Test
    fun malformedHevcCodecSpecificDataIsRejected() {
        val truncated = hevcRecord(byteArrayOf(0x40, 0x01), byteArrayOf())
            .copyOfRange(0, 25)

        assertEquals(0, MediaCodecSupport.hevcCodecSpecificData(truncated).size)
    }

    @Test
    fun malformedSecondNalRejectsTheWholeAccessUnit() {
        val payload = byteArrayOf(0, 0, 0, 2, 0x26, 1, 0, 0, 0, 8, 0x02, 1)
        assertEquals(0, MediaCodecSupport.toAnnexB(payload).size)
    }

    @Test
    fun trailingPartialLengthRejectsTheWholeAccessUnit() {
        assertEquals(0, MediaCodecSupport.toAnnexB(byteArrayOf(0, 0, 0, 2, 0x26, 1, 0)).size)
    }

    @Test
    fun incompleteHevcParameterSetsAreRejected() {
        assertEquals(0, MediaCodecSupport.hevcCodecSpecificData(hevcRecord(byteArrayOf(0x40, 1))).size)
    }

    @Test
    fun hevcCsdOrdersParameterSetsAndPreservesSei() {
        val vps = byteArrayOf(0x40, 1)
        val sps = byteArrayOf(0x42, 1, 2)
        val pps = byteArrayOf(0x44, 1)
        val sei = byteArrayOf(0x4e, 1, 2)
        val start = byteArrayOf(0, 0, 0, 1)
        assertArrayEquals(start + vps + start + sps + start + pps + start + sei,
            MediaCodecSupport.hevcCodecSpecificData(hevcRecord(pps, sei, sps, vps)))
    }

    @Test
    fun hugeNalLengthDoesNotOverflowBoundsCheck() {
        assertEquals(0, MediaCodecSupport.toAnnexB(byteArrayOf(0x7f, -1, -1, -1, 0x26, 1)).size)
    }

    @Test
    fun directAdtsWriteMatchesAllocatedFrameForAnRtpSlice() {
        val rtp = byteArrayOf(
            0x80.toByte(), 0x60, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3,
            0x11, 0x22, 0x33, 0x44,
        )
        val output = ByteBuffer.allocateDirect(32)

        MediaCodecSupport.putAdtsFrame(
            output,
            rtp,
            offset = 12,
            length = 4,
            sampleRate = 48_000,
            channels = 2,
        )
        output.flip()
        val actual = ByteArray(output.remaining())
        output.get(actual)

        assertArrayEquals(
            MediaCodecSupport.adtsFrame(byteArrayOf(0x11, 0x22, 0x33, 0x44), 48_000, 2),
            actual,
        )
    }

    @Test
    fun directAdtsWriteRejectsInvalidSourceWindowsAndSmallTargets() {
        val source = ByteArray(8)

        assertThrows(IllegalArgumentException::class.java) {
            MediaCodecSupport.putAdtsFrame(
                ByteBuffer.allocate(16),
                source,
                offset = 7,
                length = 2,
                sampleRate = 48_000,
                channels = 2,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaCodecSupport.putAdtsFrame(
                ByteBuffer.allocate(8),
                source,
                offset = 0,
                length = 8,
                sampleRate = 48_000,
                channels = 2,
            )
        }
    }

    @Test
    fun adtsFrameSkipsAnAccessUnitTooLargeForItsThirteenBitLength() {
        val oversize = ByteArray(MediaCodecSupport.MAX_ADTS_ACCESS_UNIT_BYTES + 1)

        assertArrayEquals(ByteArray(0), MediaCodecSupport.adtsFrame(oversize, 48_000, 2))

        val target = ByteBuffer.allocate(oversize.size + 7)
        assertFalse(
            MediaCodecSupport.putAdtsFrame(
                target,
                oversize,
                offset = 0,
                length = oversize.size,
                sampleRate = 48_000,
                channels = 2,
            ),
        )
        assertEquals(0, target.position())
    }

    @Test
    fun adtsFrameKeepsTheMaximumLengthInsideThirteenBits() {
        val accessUnit = ByteArray(MediaCodecSupport.MAX_ADTS_ACCESS_UNIT_BYTES)

        val frame = MediaCodecSupport.adtsFrame(accessUnit, 48_000, 2)

        assertEquals(MediaCodecSupport.MAX_ADTS_ACCESS_UNIT_BYTES + 7, frame.size)
        val frameLength =
            ((frame[3].toInt() and 0x3) shl 11) or
                ((frame[4].toInt() and 0xff) shl 3) or
                ((frame[5].toInt() and 0xff) ushr 5)
        assertEquals(0x1fff, frameLength)
    }

    private fun hevcRecord(vararg parameterSets: ByteArray): ByteArray {
        var size = 23
        parameterSets.forEach { size += 5 + it.size }
        val record = ByteArray(size)
        record[0] = 1
        record[21] = 3
        record[22] = parameterSets.size.toByte()
        var cursor = 23
        parameterSets.forEachIndexed { index, parameterSet ->
            record[cursor++] = if (parameterSet.isEmpty()) (32 + index).toByte()
            else ((parameterSet[0].toInt() ushr 1) and 0x3f).toByte()
            record[cursor++] = 0
            record[cursor++] = 1
            record[cursor++] = (parameterSet.size ushr 8).toByte()
            record[cursor++] = parameterSet.size.toByte()
            parameterSet.copyInto(record, cursor)
            cursor += parameterSet.size
        }
        return record
    }
}
