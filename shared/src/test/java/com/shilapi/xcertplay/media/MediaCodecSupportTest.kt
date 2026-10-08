package com.shilapi.xcertplay.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import com.shilapi.xcertplay.airplay.VideoCodec
import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse

class MediaCodecSupportTest {
    @Test fun truncatedAccessUnitIsRejectedInsteadOfSubmittingItsValidPrefix() {
        assertEquals(0, MediaCodecSupport.toAnnexB(byteArrayOf(0, 0, 0, 2, 0x41, 1, 0, 0, 0, 9, 0x41)).size)
        assertEquals(0, MediaCodecSupport.toAnnexB(byteArrayOf(0, 0, 0, 2, 0x41, 1, 0)).size)
    }

    @Test fun findsRandomAccessAfterParameterSetsButNeverOnInterframes() {
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 10)
        assertTrue(MediaCodecSupport.isRandomAccess(sps + byteArrayOf(0, 0, 1, 0x65, 20), VideoCodec.H264))
        assertFalse(MediaCodecSupport.isRandomAccess(sps + byteArrayOf(0, 0, 1, 0x41, 20), VideoCodec.H264))
        for (type in 16..21) assertTrue(MediaCodecSupport.isRandomAccess(byteArrayOf(0, 0, 0, 1, (type shl 1).toByte(), 1, 20), VideoCodec.H265))
        assertFalse(MediaCodecSupport.isRandomAccess(byteArrayOf(0, 0, 0, 1, 2, 1, 20), VideoCodec.H265))
    }

    @Test
    fun lengthPrefixedNalUnitsBecomeOneAnnexBBuffer() {
        val first = byteArrayOf(0x40, 0x01)
        val second = byteArrayOf(0x42, 0x01, 0x02)
        val lengthPrefixed =
            byteArrayOf(0, 0, 0, first.size.toByte()) + first +
                byteArrayOf(0, 0, 0, second.size.toByte()) + second

        val converted = MediaCodecSupport.toAnnexB(lengthPrefixed)

        assertSame(lengthPrefixed, converted)
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + first +
                byteArrayOf(0, 0, 0, 1) + second,
            converted,
        )
    }

    @Test
    fun fourByteAnnexBInputUsesTheOriginalBuffer() {
        val annexB = byteArrayOf(0, 0, 0, 1, 0x65, 0x01)

        assertSame(annexB, MediaCodecSupport.toAnnexB(annexB))
    }

    @Test
    fun threeByteAndMixedAnnexBStartCodesAreNormalized() {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1f)
        val pps = byteArrayOf(0x68, 0xce.toByte(), 0x06, 0xe2.toByte())
        val idr = byteArrayOf(0x65, 0x01)
        val accessUnit =
            byteArrayOf(0, 0, 1) + sps +
                byteArrayOf(0, 0, 0, 1) + pps +
                byteArrayOf(0, 0, 1) + idr

        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + sps +
                byteArrayOf(0, 0, 0, 1) + pps +
                byteArrayOf(0, 0, 0, 1) + idr,
            MediaCodecSupport.toAnnexB(accessUnit),
        )
    }

    @Test
    fun validLengthPrefixThatLooksLikeThreeByteStartCodeIsConverted() {
        val nalu = ByteArray(0x165) { 0x41 }
        val lengthPrefixed = byteArrayOf(0, 0, 1, 0x65) + nalu

        assertArrayEquals(
            byteArrayOf(0, 0, 0, 1) + nalu,
            MediaCodecSupport.toAnnexB(lengthPrefixed),
        )
    }

    @Test
    fun annexBAvcParameterSetsAreExtractedForCarLife() {
        val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1f)
        val pps = byteArrayOf(0x68, 0xce.toByte(), 0x06, 0xe2.toByte())
        val accessUnit =
            byteArrayOf(0, 0, 0, 1) + sps +
                byteArrayOf(0, 0, 1) + pps +
                byteArrayOf(0, 0, 0, 1, 0x65, 0x01)

        val parameterSets = MediaCodecSupport.avcParameterSets(accessUnit)

        assertArrayEquals(sps, parameterSets.first)
        assertArrayEquals(pps, parameterSets.second)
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
    fun directAdtsHeaderMatchesCombinedFrame() {
        val accessUnit = byteArrayOf(1, 2, 3, 4)
        val direct = ByteBuffer.allocate(MediaCodecSupport.ADTS_HEADER_BYTES + accessUnit.size)

        MediaCodecSupport.writeAdtsHeader(direct, accessUnit.size, 48_000, 2)
        direct.put(accessUnit)

        assertArrayEquals(
            MediaCodecSupport.adtsFrame(accessUnit, 48_000, 2),
            direct.array(),
        )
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
            record[cursor++] = (32 + index).toByte()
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
