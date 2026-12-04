package com.geekplay.media

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Pure byte helpers that convert projection screen/audio payloads into the
 * records Android MediaCodec and AudioTrack expect. Kept free of Android types
 * so they stay testable on the JVM.
 */
object MediaCodecSupport {
    private val START_CODE = byteArrayOf(0x00, 0x00, 0x00, 0x01)

    /** Largest AAC-LC access unit whose ADTS frame_length still fits in 13 bits. */
    internal const val MAX_ADTS_ACCESS_UNIT_BYTES = 0x1fff - 7

    /** Splits an AVCDecoderConfigurationRecord into raw first SPS and first PPS. */
    fun avcParameterSets(codecData: ByteArray): Pair<ByteArray, ByteArray> {
        if (codecData.firstOrNull()?.toInt() != 1) {
            return annexBAvcParameterSets(codecData)
        }
        if (codecData.size < 7) return emptySet()
        var cursor = 6
        val sps = readParameterSets(codecData, cursor, codecData[5].toInt() and 0x1f)
        cursor += sps.sumOf { it.size + 2 }
        if (cursor >= codecData.size) return emptySet()
        val pps = readParameterSets(codecData, cursor + 1, codecData[cursor].toInt() and 0xff)
        return (sps.firstOrNull() ?: ByteArray(0)) to (pps.firstOrNull() ?: ByteArray(0))
    }

    private fun annexBAvcParameterSets(data: ByteArray): Pair<ByteArray, ByteArray> {
        var sps = ByteArray(0)
        var pps = ByteArray(0)
        annexBNalUnits(data).forEach { unit ->
            when (unit.firstOrNull()?.toInt()?.and(0x1f)) {
                AVC_NAL_SPS -> if (sps.isEmpty()) sps = unit
                AVC_NAL_PPS -> if (pps.isEmpty()) pps = unit
            }
        }
        return sps to pps
    }

    /**
     * Converts an HEVCDecoderConfigurationRecord (hvcC) into Annex B VPS/SPS/PPS CSD.
     *
     * Android video decoders expect the initialization data as NAL units with start codes,
     * not as the raw ISO-BMFF hvcC record.
     */
    fun hevcCodecSpecificData(codecData: ByteArray): ByteArray {
        if (codecData.size < HEVC_FIXED_RECORD_SIZE || codecData[0].toInt() != 1) {
            return ByteArray(0)
        }

        var cursor = HEVC_ARRAY_COUNT_OFFSET
        val arrayCount = codecData[cursor++].toInt() and 0xff
        val sets = sortedMapOf<Int, MutableList<ByteArray>>()
        repeat(arrayCount) {
            if (cursor + 3 > codecData.size) return ByteArray(0)
            val type = codecData[cursor++].toInt() and 0x3f
            val count = readU16Be(codecData, cursor)
            cursor += 2
            repeat(count) {
                if (cursor + 2 > codecData.size) return ByteArray(0)
                val length = readU16Be(codecData, cursor)
                cursor += 2
                if (length < 2 || length > codecData.size - cursor) return ByteArray(0)
                if (((codecData[cursor].toInt() ushr 1) and 0x3f) != type ||
                    codecData[cursor].toInt() and 0x80 != 0 ||
                    codecData[cursor + 1].toInt() and 7 == 0
                ) return ByteArray(0)
                if (type in 32..34 || type == 39 || type == 40) {
                    sets.getOrPut(type) { mutableListOf() }.add(codecData.copyOfRange(cursor, cursor + length))
                }
                cursor += length
            }
        }
        if ((32..34).any { sets[it].isNullOrEmpty() }) return ByteArray(0)
        return ByteArrayOutputStream().apply {
            sets.values.flatten().forEach { write(START_CODE); write(it) }
        }.toByteArray()
    }

    /** Converts a complete access unit; never feeds a valid prefix of a damaged picture. */
    fun toAnnexB(
        lengthPrefixed: ByteArray,
        lengthSize: Int = 4,
        allowAnnexB: Boolean = true,
    ): ByteArray {
        if (allowAnnexB && startCodeSize(lengthPrefixed, 0) != 0) {
            return normalizeAnnexB(lengthPrefixed)
        }
        if (lengthSize !in listOf(1, 2, 4)) return ByteArray(0)
        val nalCount = countLengthPrefixedUnits(lengthPrefixed, lengthSize)
        if (nalCount <= 0) return ByteArray(0)
        if (lengthSize == 4) {
            var cursor = 0
            repeat(nalCount) {
                val length = readLength(lengthPrefixed, cursor, lengthSize)
                lengthPrefixed[cursor] = 0
                lengthPrefixed[cursor + 1] = 0
                lengthPrefixed[cursor + 2] = 0
                lengthPrefixed[cursor + 3] = 1
                cursor += lengthSize + length
            }
            return lengthPrefixed
        }

        val expandedSize = lengthPrefixed.size.toLong() + nalCount.toLong() * (4 - lengthSize)
        if (expandedSize > Int.MAX_VALUE) return ByteArray(0)
        val output = ByteArray(expandedSize.toInt())
        var cursor = 0
        var outputCursor = 0
        while (cursor < lengthPrefixed.size) {
            val length = readLength(lengthPrefixed, cursor, lengthSize)
            cursor += lengthSize
            START_CODE.copyInto(output, outputCursor)
            outputCursor += START_CODE.size
            lengthPrefixed.copyInto(output, outputCursor, cursor, cursor + length)
            cursor += length
            outputCursor += length
        }
        return output
    }

    /** Converts only valid leased bytes, preserving in-place conversion for four-byte lengths. */
    fun toAnnexB(
        payload: VideoPayload,
        pool: VideoPayloadPool,
        lengthSize: Int = 4,
        allowAnnexB: Boolean = true,
    ): VideoPayload {
        val bytes = payload.bytes
        val length = payload.length
        val annexB = allowAnnexB && startCodeSize(bytes, 0, length) != 0
        var extraPrefixes = 0
        var count = 0
        if (annexB) {
            var cursor = 0
            while (cursor < length) {
                val prefix = startCodeSize(bytes, cursor, length)
                if (prefix == 0) return emptyVideoPayload(payload)
                if (prefix == 3) extraPrefixes++
                val start = cursor + prefix
                cursor = start
                while (cursor < length && startCodeSize(bytes, cursor, length) == 0) cursor++
                if (cursor == start) return emptyVideoPayload(payload)
                count++
            }
        } else {
            if (lengthSize !in listOf(1, 2, 4)) return emptyVideoPayload(payload)
            count = countLengthPrefixedUnits(bytes, lengthSize, length)
        }
        if (count <= 0) return emptyVideoPayload(payload)
        if (annexB && extraPrefixes == 0) return payload
        if (!annexB && lengthSize == 4) {
            var cursor = 0
            repeat(count) {
                val unitLength = readLength(bytes, cursor, lengthSize)
                START_CODE.copyInto(bytes, cursor)
                cursor += lengthSize + unitLength
            }
            return payload
        }
        val expanded = length.toLong() + if (annexB) extraPrefixes.toLong() else count.toLong() * (4 - lengthSize)
        if (expanded > Int.MAX_VALUE) return emptyVideoPayload(payload)
        val output = pool.acquire(expanded.toInt())
        try {
            var cursor = 0
            var target = 0
            while (cursor < length) {
                val start: Int
                val end: Int
                if (annexB) {
                    start = cursor + startCodeSize(bytes, cursor, length)
                    cursor = start
                    while (cursor < length && startCodeSize(bytes, cursor, length) == 0) cursor++
                    end = cursor
                } else {
                    val unitLength = readLength(bytes, cursor, lengthSize)
                    start = cursor + lengthSize
                    end = start + unitLength
                    cursor = end
                }
                START_CODE.copyInto(output.bytes, target)
                target += START_CODE.size
                bytes.copyInto(output.bytes, target, start, end)
                target += end - start
            }
            return output
        } catch (error: Throwable) {
            output.close()
            throw error
        } finally {
            payload.close()
        }
    }

    private fun emptyVideoPayload(payload: VideoPayload): VideoPayload {
        payload.close()
        return VideoPayload.owned(ByteArray(0))
    }

    /** Raw NAL units from either three- or four-byte Annex B start codes. */
    fun annexBNalUnits(bytes: ByteArray): List<ByteArray> {
        if (startCodeSize(bytes, 0) == 0) return emptyList()
        val units = mutableListOf<ByteArray>()
        var cursor = 0
        while (cursor < bytes.size) {
            val prefix = startCodeSize(bytes, cursor)
            if (prefix == 0) return emptyList()
            val start = cursor + prefix
            cursor = start
            while (cursor < bytes.size && startCodeSize(bytes, cursor) == 0) cursor++
            if (cursor == start) return emptyList()
            units.add(bytes.copyOfRange(start, cursor))
        }
        return units
    }

    private fun startCodeSize(bytes: ByteArray, offset: Int, length: Int = bytes.size): Int {
        if (offset > length - 3 || bytes[offset] != 0.toByte() || bytes[offset + 1] != 0.toByte()) return 0
        if (bytes[offset + 2] == 1.toByte()) return 3
        return if (offset <= length - 4 && bytes[offset + 2] == 0.toByte() && bytes[offset + 3] == 1.toByte()) 4 else 0
    }

    private fun normalizeAnnexB(bytes: ByteArray): ByteArray {
        var cursor = 0
        var unitCount = 0
        var threeBytePrefixes = 0
        while (cursor < bytes.size) {
            val prefixSize = startCodeSize(bytes, cursor)
            if (prefixSize == 0) return ByteArray(0)
            if (prefixSize == 3) threeBytePrefixes++
            val unitStart = cursor + prefixSize
            cursor = unitStart
            while (cursor < bytes.size && startCodeSize(bytes, cursor) == 0) cursor++
            if (cursor == unitStart) return ByteArray(0)
            unitCount++
        }
        if (unitCount == 0) return ByteArray(0)
        if (threeBytePrefixes == 0) return bytes
        if (bytes.size > Int.MAX_VALUE - threeBytePrefixes) return ByteArray(0)
        val output = ByteArray(bytes.size + threeBytePrefixes)
        cursor = 0
        var outputCursor = 0
        while (cursor < bytes.size) {
            val unitStart = cursor + startCodeSize(bytes, cursor)
            cursor = unitStart
            while (cursor < bytes.size && startCodeSize(bytes, cursor) == 0) cursor++
            START_CODE.copyInto(output, outputCursor)
            outputCursor += START_CODE.size
            bytes.copyInto(output, outputCursor, unitStart, cursor)
            outputCursor += cursor - unitStart
        }
        return output
    }

    private fun countLengthPrefixedUnits(bytes: ByteArray, lengthSize: Int, size: Int = bytes.size): Int {
        var cursor = 0
        var count = 0
        while (cursor < size) {
            if (lengthSize > size - cursor) return -1
            val length = readLength(bytes, cursor, lengthSize)
            cursor += lengthSize
            if (length <= 0 || length > size - cursor) return -1
            cursor += length
            count++
        }
        return count
    }

    private fun readLength(bytes: ByteArray, offset: Int, lengthSize: Int): Int {
        var length = 0
        repeat(lengthSize) { length = (length shl 8) or (bytes[offset + it].toInt() and 0xff) }
        return length
    }

    /** Wraps one raw AAC-LC access unit in an ADTS frame, or returns empty if it cannot fit. */
    fun adtsFrame(accessUnit: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        if (accessUnit.size > MAX_ADTS_ACCESS_UNIT_BYTES) return ByteArray(0)
        val output = ByteBuffer.allocate(accessUnit.size + 7)
        if (!putAdtsFrame(output, accessUnit, 0, accessUnit.size, sampleRate, channels)) {
            return ByteArray(0)
        }
        return output.array()
    }

    /**
     * Writes directly into a codec input buffer, including when the source is an RTP slice.
     * Returns false without writing when the access unit cannot fit an ADTS frame.
     */
    fun putAdtsFrame(
        target: ByteBuffer,
        source: ByteArray,
        offset: Int,
        length: Int,
        sampleRate: Int,
        channels: Int,
    ): Boolean {
        require(offset >= 0 && length >= 0 && offset <= source.size - length)
        require(target.remaining() >= length + 7) { "AAC input buffer too small" }
        if (length > MAX_ADTS_ACCESS_UNIT_BYTES) return false
        val frequencyIndex = aacFrequencyIndex(sampleRate)
        val channelConfig = channels.coerceIn(1, 7)
        val frameLength = length + 7
        target.put(0xff.toByte())
        target.put(0xf1.toByte())
        target.put(((1 shl 6) or (frequencyIndex shl 2) or (channelConfig ushr 2)).toByte())
        // aac_frame_length is 13 bits: only its top two bits live in byte 3.
        target.put((((channelConfig and 3) shl 6) or ((frameLength ushr 11) and 0x3)).toByte())
        target.put((frameLength ushr 3).toByte())
        target.put((((frameLength and 7) shl 5) or 0x1f).toByte())
        target.put(0xfc.toByte())
        target.put(source, offset, length)
        return true
    }

    /** Extracts one RFC 3640 AAC access unit for callers that need an owned byte array. */
    fun aacAccessUnit(rtpPayload: ByteArray): ByteArray {
        if (rtpPayload.size < 4) return ByteArray(0)
        val headerBits = readU16Be(rtpPayload, 0)
        if (headerBits < 16 || headerBits % 16 != 0) return ByteArray(0)
        val headerBytes = headerBits / 8
        if (2 + headerBytes > rtpPayload.size) return ByteArray(0)
        val auSize = (readU16Be(rtpPayload, 2) shr 3) and 0x1fff
        val start = 2 + headerBytes
        val end = minOf(start + auSize, rtpPayload.size)
        return if (end <= start) ByteArray(0) else rtpPayload.copyOfRange(start, end)
    }

    /** MPEG-4 sampling frequency index used by both ADTS and AudioSpecificConfig. */
    fun aacFrequencyIndex(sampleRate: Int): Int = when (sampleRate) {
        96_000 -> 0
        88_200 -> 1
        64_000 -> 2
        48_000 -> 3
        44_100 -> 4
        32_000 -> 5
        24_000 -> 6
        22_050 -> 7
        16_000 -> 8
        12_000 -> 9
        11_025 -> 10
        8_000 -> 11
        7_350 -> 12
        else -> 3
    }

    private fun emptySet(): Pair<ByteArray, ByteArray> = ByteArray(0) to ByteArray(0)

    private fun readParameterSets(source: ByteArray, offset: Int, count: Int): List<ByteArray> {
        val sets = ArrayList<ByteArray>(count)
        var cursor = offset
        var index = 0
        while (index < count && cursor + 2 <= source.size) {
            index++
            val length = readU16Be(source, cursor)
            cursor += 2
            if (cursor + length > source.size) break
            sets.add(source.copyOfRange(cursor, cursor + length))
            cursor += length
        }
        return sets
    }

    private fun readU16Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 8) or (source[offset + 1].toInt() and 0xff)

    private const val HEVC_FIXED_RECORD_SIZE = 23
    private const val HEVC_ARRAY_COUNT_OFFSET = 22
    private const val AVC_NAL_SPS = 7
    private const val AVC_NAL_PPS = 8
}
