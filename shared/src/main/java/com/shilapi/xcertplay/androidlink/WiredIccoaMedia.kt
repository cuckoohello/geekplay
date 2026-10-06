package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class RtpPacket(
    val sequenceNumber: Int,
    val timestamp: Long,
    val payloadType: Int,
    val marker: Boolean,
    val payload: ByteArray,
)

internal object RtpPacketParser {
    fun parse(packet: ByteArray): RtpPacket {
        if (packet.size < HEADER_SIZE) throw IOException("RTP packet is shorter than 12 bytes")
        val first = packet[0].toInt() and 0xff
        if (first ushr 6 != VERSION) throw IOException("Unsupported RTP version ${first ushr 6}")

        var packetEnd = packet.size
        if (first and PADDING_FLAG != 0) {
            val paddingLength = packet.last().toInt() and 0xff
            if (paddingLength == 0 || paddingLength > packet.size - HEADER_SIZE) {
                throw IOException("Invalid RTP padding length $paddingLength")
            }
            packetEnd -= paddingLength
        }

        val csrcCount = first and CSRC_COUNT_MASK
        var payloadOffset = HEADER_SIZE + csrcCount * CSRC_SIZE
        if (payloadOffset > packetEnd) throw IOException("Truncated RTP CSRC list")
        if (first and EXTENSION_FLAG != 0) {
            if (payloadOffset + EXTENSION_HEADER_SIZE > packetEnd) {
                throw IOException("Truncated RTP extension header")
            }
            val extensionWords = unsignedShort(packet, payloadOffset + 2)
            payloadOffset += EXTENSION_HEADER_SIZE + extensionWords * 4
            if (payloadOffset > packetEnd) throw IOException("Truncated RTP extension")
        }

        return RtpPacket(
            sequenceNumber = unsignedShort(packet, 2),
            timestamp = unsignedInt(packet, 4),
            payloadType = packet[1].toInt() and PAYLOAD_TYPE_MASK,
            marker = packet[1].toInt() and MARKER_FLAG != 0,
            payload = packet.copyOfRange(payloadOffset, packetEnd),
        )
    }

    private fun unsignedShort(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or
            (bytes[offset + 1].toInt() and 0xff)

    private fun unsignedInt(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xff) shl 24) or
            ((bytes[offset + 1].toLong() and 0xff) shl 16) or
            ((bytes[offset + 2].toLong() and 0xff) shl 8) or
            (bytes[offset + 3].toLong() and 0xff)

    private const val HEADER_SIZE = 12
    private const val VERSION = 2
    private const val PADDING_FLAG = 0x20
    private const val EXTENSION_FLAG = 0x10
    private const val CSRC_COUNT_MASK = 0x0f
    private const val CSRC_SIZE = 4
    private const val EXTENSION_HEADER_SIZE = 4
    private const val MARKER_FLAG = 0x80
    private const val PAYLOAD_TYPE_MASK = 0x7f
}

internal class WiredIccoaMediaReceiver(
    private val port: Int,
    private val listener: AndroidLinkProjectionListener,
    private val onFailure: (Throwable) -> Unit,
    private val onConnected: () -> Unit = {},
    private val onRtpPacket: () -> Unit = {},
    private val onTransportStreamPayload: () -> Unit = {},
) : Closeable {
    private val running = AtomicBoolean(false)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "android-link-rtp").apply { isDaemon = true }
    }
    private val demuxer = MpegTsDemuxer(listener)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var clientSocket: Socket? = null
    private var previousSequenceNumber: Int? = null

    var localPort: Int = -1
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            serverSocket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(loopbackAddress(), port))
                this@WiredIccoaMediaReceiver.localPort = localPort
            }
        } catch (error: Throwable) {
            running.set(false)
            throw error
        }
        worker.execute(::receiveLoop)
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { clientSocket?.close() }
        clientSocket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        worker.shutdownNow()
        demuxer.reset()
    }

    private fun receiveLoop() {
        try {
            val accepted = requireNotNull(serverSocket).accept()
            if (!running.get()) {
                accepted.close()
                return
            }
            clientSocket = accepted
            accepted.tcpNoDelay = true
            accepted.receiveBufferSize = SOCKET_BUFFER_SIZE
            onConnected()
            val input = accepted.getInputStream()
            while (running.get()) {
                val packetSize = input.readUnsignedShortOrNull()
                    ?: throw EOFException("ICCOA RTP socket ended")
                if (packetSize !in MIN_RTP_PACKET_SIZE..MAX_RTP_PACKET_SIZE) {
                    throw IOException("Invalid ICCOA RTP packet length $packetSize")
                }
                consumePacket(input.readExactly(packetSize))
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(error)
        } finally {
            runCatching { clientSocket?.close() }
            clientSocket = null
        }
    }

    private fun consumePacket(bytes: ByteArray) {
        val packet = RtpPacketParser.parse(bytes)
        onRtpPacket()
        val previous = previousSequenceNumber
        if (previous != null && packet.sequenceNumber != (previous + 1) and 0xffff) {
            demuxer.signalDiscontinuity()
        }
        previousSequenceNumber = packet.sequenceNumber
        if (packet.payloadType == MPEG_TS_PAYLOAD_TYPE) {
            onTransportStreamPayload()
            demuxer.consume(packet.payload)
        }
    }

    private fun loopbackAddress(): InetAddress =
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun InputStream.readUnsignedShortOrNull(): Int? {
        val high = read()
        if (high < 0) return null
        val low = read()
        if (low < 0) throw EOFException("Truncated ICCOA RTP length")
        return (high shl 8) or low
    }

    private fun InputStream.readExactly(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < bytes.size) {
            val count = read(bytes, offset, bytes.size - offset)
            if (count < 0) throw EOFException("Truncated ICCOA RTP packet")
            offset += count
        }
        return bytes
    }

    companion object {
        private const val MPEG_TS_PAYLOAD_TYPE = 33
        private const val MIN_RTP_PACKET_SIZE = 12
        private const val MAX_RTP_PACKET_SIZE = 65_535
        private const val SOCKET_BUFFER_SIZE = 327_680
    }
}

internal class MpegTsDemuxer(
    private val listener: AndroidLinkProjectionListener,
) {
    private val psiAssemblers = mutableMapOf(0 to PsiSectionAssembler())
    private val continuityCounters = mutableMapOf<Int, Int>()
    private val videoPes = PesAssembler(::onVideoPes)
    private val audioPes = PesAssembler(::onAudioPes)
    private val pendingVideo = ArrayDeque<ByteArray>()
    private val adtsParser = AdtsStreamParser(::onAudioFormat, ::onAudioFrame)
    private var pmtPid: Int? = null
    private var videoPid: Int? = null
    private var audioPid: Int? = null
    private var videoDimensions: Pair<Int, Int>? = null
    private var pendingVideoBytes = 0
    private var waitingForVideoIdr = false

    fun consume(payload: ByteArray) {
        if (payload.isEmpty() || payload.size % TS_PACKET_SIZE != 0) {
            throw IOException("RTP payload is not aligned to 188-byte MPEG-TS packets")
        }
        var offset = 0
        while (offset < payload.size) {
            consumePacket(payload, offset)
            offset += TS_PACKET_SIZE
        }
    }

    fun signalDiscontinuity() {
        videoPes.reset()
        audioPes.reset()
        adtsParser.reset()
        psiAssemblers.values.forEach(PsiSectionAssembler::reset)
        continuityCounters.clear()
        pendingVideo.clear()
        pendingVideoBytes = 0
        waitingForVideoIdr = videoPid != null
    }

    fun reset() {
        signalDiscontinuity()
        psiAssemblers.clear()
        psiAssemblers[0] = PsiSectionAssembler()
        pmtPid = null
        videoPid = null
        audioPid = null
        videoDimensions = null
        pendingVideo.clear()
        pendingVideoBytes = 0
        waitingForVideoIdr = false
    }

    private fun consumePacket(packet: ByteArray, start: Int) {
        if (packet[start].toInt() and 0xff != TS_SYNC_BYTE) {
            throw IOException("Invalid MPEG-TS sync byte")
        }
        val second = packet[start + 1].toInt() and 0xff
        if (second and TRANSPORT_ERROR_FLAG != 0) {
            throw IOException("MPEG-TS transport error indicator is set")
        }
        val payloadUnitStart = second and PAYLOAD_START_FLAG != 0
        val pid = ((second and PID_HIGH_MASK) shl 8) or
            (packet[start + 2].toInt() and 0xff)
        val fourth = packet[start + 3].toInt() and 0xff
        if (fourth and SCRAMBLING_MASK != 0) {
            throw IOException("Encrypted MPEG-TS payload is unsupported")
        }
        val adaptationControl = fourth ushr 4 and 0x03
        if (adaptationControl == 0) throw IOException("Invalid MPEG-TS adaptation control")

        var payloadOffset = start + TS_HEADER_SIZE
        var discontinuity = false
        if (adaptationControl == 2 || adaptationControl == 3) {
            val adaptationLength = packet[payloadOffset].toInt() and 0xff
            if (payloadOffset + 1 + adaptationLength > start + TS_PACKET_SIZE) {
                throw IOException("Truncated MPEG-TS adaptation field")
            }
            if (adaptationLength > 0) {
                discontinuity =
                    packet[payloadOffset + 1].toInt() and DISCONTINUITY_FLAG != 0
            }
            payloadOffset += 1 + adaptationLength
        }
        if (discontinuity) {
            resetPid(pid)
            continuityCounters.remove(pid)
        }
        if (adaptationControl == 2 || payloadOffset >= start + TS_PACKET_SIZE) return

        val continuityCounter = fourth and CONTINUITY_MASK
        val previousCounter = continuityCounters[pid]
        if (previousCounter != null && !discontinuity) {
            if (continuityCounter == previousCounter) return
            if (continuityCounter != (previousCounter + 1) and CONTINUITY_MASK) {
                resetPid(pid)
            }
        }
        continuityCounters[pid] = continuityCounter

        val data = packet.copyOfRange(payloadOffset, start + TS_PACKET_SIZE)
        when (pid) {
            0, pmtPid -> consumePsi(pid, payloadUnitStart, data)
            videoPid -> videoPes.consume(payloadUnitStart, data)
            audioPid -> audioPes.consume(payloadUnitStart, data)
        }
    }

    private fun consumePsi(pid: Int, payloadUnitStart: Boolean, payload: ByteArray) {
        val assembler = psiAssemblers.getOrPut(pid) { PsiSectionAssembler() }
        assembler.consume(payloadUnitStart, payload).forEach { section ->
            when (section.firstOrNull()?.toInt()?.and(0xff)) {
                PAT_TABLE_ID -> parsePat(section)
                PMT_TABLE_ID -> parsePmt(section)
            }
        }
    }

    private fun parsePat(section: ByteArray) {
        if (section.size < PAT_MINIMUM_SIZE || section[0].toInt() and 0xff != PAT_TABLE_ID) return
        val sectionEnd = section.size - CRC_SIZE
        var offset = PAT_PROGRAMS_OFFSET
        while (offset + 4 <= sectionEnd) {
            val programNumber = unsignedShort(section, offset)
            val candidatePid = ((section[offset + 2].toInt() and 0x1f) shl 8) or
                (section[offset + 3].toInt() and 0xff)
            offset += 4
            if (programNumber == 0) continue
            if (pmtPid != candidatePid) {
                pmtPid?.let(psiAssemblers::remove)
                pmtPid = candidatePid
                psiAssemblers[candidatePid] = PsiSectionAssembler()
            }
            return
        }
    }

    private fun parsePmt(section: ByteArray) {
        if (section.size < PMT_MINIMUM_SIZE || section[0].toInt() and 0xff != PMT_TABLE_ID) return
        val sectionEnd = section.size - CRC_SIZE
        val programInfoLength = ((section[10].toInt() and 0x0f) shl 8) or
            (section[11].toInt() and 0xff)
        var offset = PMT_STREAMS_OFFSET + programInfoLength
        if (offset > sectionEnd) throw IOException("Invalid MPEG-TS PMT program descriptor")
        var nextVideoPid: Int? = null
        var nextAudioPid: Int? = null
        while (offset + 5 <= sectionEnd) {
            val streamType = section[offset].toInt() and 0xff
            val elementaryPid = ((section[offset + 1].toInt() and 0x1f) shl 8) or
                (section[offset + 2].toInt() and 0xff)
            val infoLength = ((section[offset + 3].toInt() and 0x0f) shl 8) or
                (section[offset + 4].toInt() and 0xff)
            if (offset + 5 + infoLength > sectionEnd) {
                throw IOException("Truncated MPEG-TS PMT stream descriptor")
            }
            when (streamType) {
                STREAM_TYPE_H264 -> if (nextVideoPid == null) nextVideoPid = elementaryPid
                STREAM_TYPE_AAC_ADTS -> if (nextAudioPid == null) nextAudioPid = elementaryPid
            }
            offset += 5 + infoLength
        }
        if (videoPid != nextVideoPid) {
            videoPes.reset()
            pendingVideo.clear()
            pendingVideoBytes = 0
            waitingForVideoIdr = nextVideoPid != null
        }
        if (audioPid != nextAudioPid) {
            audioPes.reset()
            adtsParser.reset()
        }
        videoPid = nextVideoPid
        audioPid = nextAudioPid
    }

    private fun resetPid(pid: Int) {
        when (pid) {
            0, pmtPid -> psiAssemblers[pid]?.reset()
            videoPid -> {
                videoPes.reset()
                pendingVideo.clear()
                pendingVideoBytes = 0
                waitingForVideoIdr = true
            }
            audioPid -> {
                audioPes.reset()
                adtsParser.reset()
            }
        }
    }

    private fun onVideoPes(payload: ByteArray) {
        val annexBOffset = findAnnexBStart(payload)
        if (annexBOffset < 0) return
        val accessUnit = payload.copyOfRange(annexBOffset, payload.size)
        if (waitingForVideoIdr) {
            if (!H264SpsParser.containsIdr(accessUnit)) return
            waitingForVideoIdr = false
        }
        if (videoDimensions == null) {
            val dimensions = H264SpsParser.dimensions(accessUnit)
            if (dimensions == null) {
                if (pendingVideo.size >= MAX_PENDING_VIDEO_UNITS ||
                    pendingVideoBytes + accessUnit.size > MAX_PENDING_VIDEO_BYTES
                ) {
                    pendingVideo.clear()
                    pendingVideoBytes = 0
                }
                pendingVideo += accessUnit
                pendingVideoBytes += accessUnit.size
                return
            }
            videoDimensions = dimensions
            listener.onVideoConfigured(VIDEO_MIME_TYPE, dimensions.first, dimensions.second)
            while (pendingVideo.isNotEmpty()) listener.onVideoData(pendingVideo.removeFirst())
            pendingVideoBytes = 0
        }
        listener.onVideoData(accessUnit)
    }

    private fun onAudioPes(payload: ByteArray) {
        adtsParser.consume(payload)
    }

    private fun onAudioFormat(sampleRate: Int, channelCount: Int) {
        listener.onAudioConfigured(AAC_MIME_TYPE, sampleRate, channelCount)
    }

    private fun onAudioFrame(frame: ByteArray) {
        listener.onAudioData(CAST_MUSIC_AUDIO_TYPE, frame)
    }

    private fun findAnnexBStart(bytes: ByteArray): Int {
        for (index in 0 until bytes.size - 2) {
            if (bytes[index] != 0.toByte() || bytes[index + 1] != 0.toByte()) continue
            if (bytes[index + 2] == 1.toByte()) return index
            if (index + 3 < bytes.size &&
                bytes[index + 2] == 0.toByte() &&
                bytes[index + 3] == 1.toByte()
            ) {
                return index
            }
        }
        return -1
    }

    private fun unsignedShort(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or
            (bytes[offset + 1].toInt() and 0xff)

    companion object {
        private const val TS_PACKET_SIZE = 188
        private const val TS_SYNC_BYTE = 0x47
        private const val TS_HEADER_SIZE = 4
        private const val TRANSPORT_ERROR_FLAG = 0x80
        private const val PAYLOAD_START_FLAG = 0x40
        private const val PID_HIGH_MASK = 0x1f
        private const val SCRAMBLING_MASK = 0xc0
        private const val DISCONTINUITY_FLAG = 0x80
        private const val CONTINUITY_MASK = 0x0f
        private const val PAT_TABLE_ID = 0x00
        private const val PMT_TABLE_ID = 0x02
        private const val PAT_MINIMUM_SIZE = 12
        private const val PMT_MINIMUM_SIZE = 16
        private const val PAT_PROGRAMS_OFFSET = 8
        private const val PMT_STREAMS_OFFSET = 12
        private const val CRC_SIZE = 4
        private const val STREAM_TYPE_H264 = 0x1b
        private const val STREAM_TYPE_AAC_ADTS = 0x0f
        private const val VIDEO_MIME_TYPE = "video/avc"
        private const val AAC_MIME_TYPE = "audio/mp4a-latm"
        private const val CAST_MUSIC_AUDIO_TYPE = 16
        private const val MAX_PENDING_VIDEO_UNITS = 30
        private const val MAX_PENDING_VIDEO_BYTES = 4 * 1024 * 1024
    }
}

private class PsiSectionAssembler {
    private var buffered = ByteArray(0)
    private var waitingForPayloadStart = true

    fun consume(payloadUnitStart: Boolean, payload: ByteArray): List<ByteArray> {
        if (waitingForPayloadStart && !payloadUnitStart) return emptyList()
        var offset = 0
        val sections = mutableListOf<ByteArray>()
        if (payloadUnitStart) {
            waitingForPayloadStart = false
            if (payload.isEmpty()) throw IOException("Missing MPEG-TS PSI pointer field")
            val pointer = payload[0].toInt() and 0xff
            if (pointer > payload.size - 1) throw IOException("Invalid MPEG-TS PSI pointer")
            if (buffered.isNotEmpty()) {
                append(payload, 1, pointer)
                extractInto(sections)
                buffered = ByteArray(0)
            }
            offset = 1 + pointer
        }
        if (offset < payload.size) {
            append(payload, offset, payload.size - offset)
            extractInto(sections)
        }
        return sections
    }

    fun reset() {
        buffered = ByteArray(0)
        waitingForPayloadStart = true
    }

    private fun append(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        if (buffered.size + length > MAX_PSI_BYTES) {
            throw IOException("MPEG-TS PSI section exceeds $MAX_PSI_BYTES bytes")
        }
        buffered += bytes.copyOfRange(offset, offset + length)
    }

    private fun extractInto(output: MutableList<ByteArray>) {
        while (buffered.size >= 3) {
            if (buffered[0].toInt() and 0xff == STUFFING_BYTE) {
                buffered = ByteArray(0)
                return
            }
            val sectionLength = ((buffered[1].toInt() and 0x0f) shl 8) or
                (buffered[2].toInt() and 0xff)
            val totalLength = 3 + sectionLength
            if (sectionLength !in MIN_SECTION_LENGTH..MAX_SECTION_LENGTH) {
                throw IOException("Invalid MPEG-TS PSI section length $sectionLength")
            }
            if (buffered.size < totalLength) return
            output += buffered.copyOfRange(0, totalLength)
            buffered = buffered.copyOfRange(totalLength, buffered.size)
        }
    }

    companion object {
        private const val STUFFING_BYTE = 0xff
        private const val MIN_SECTION_LENGTH = 4
        private const val MAX_SECTION_LENGTH = 1021
        private const val MAX_PSI_BYTES = 2048
    }
}

private class PesAssembler(
    private val onPayload: (ByteArray) -> Unit,
) {
    private val bytes = ByteArrayOutputStream()
    private var active = false
    private var expectedSize: Int? = null

    fun consume(payloadUnitStart: Boolean, payload: ByteArray) {
        if (payloadUnitStart) {
            flush()
            active = true
        }
        if (!active || payload.isEmpty()) return
        if (bytes.size() + payload.size > MAX_PES_BYTES) {
            reset()
            throw IOException("MPEG-TS PES packet exceeds $MAX_PES_BYTES bytes")
        }
        bytes.write(payload)
        if (expectedSize == null && bytes.size() >= PES_PREFIX_SIZE) {
            val prefix = bytes.toByteArray()
            val declaredLength = unsignedShort(prefix, 4)
            expectedSize = if (declaredLength == 0) UNBOUNDED_SIZE
            else PES_PREFIX_SIZE + declaredLength
        }
        expectedSize
            ?.takeIf { it != UNBOUNDED_SIZE && bytes.size() >= it }
            ?.let { flush() }
    }

    fun reset() {
        bytes.reset()
        active = false
        expectedSize = null
    }

    private fun flush() {
        if (!active || bytes.size() == 0) {
            bytes.reset()
            active = false
            return
        }
        val data = bytes.toByteArray()
        bytes.reset()
        active = false
        expectedSize = null
        onPayload(parsePayload(data))
    }

    private fun parsePayload(pes: ByteArray): ByteArray {
        if (pes.size < PES_HEADER_SIZE ||
            pes[0] != 0.toByte() ||
            pes[1] != 0.toByte() ||
            pes[2] != 1.toByte()
        ) {
            throw IOException("Malformed MPEG-TS PES header")
        }
        val optionalHeaderLength = pes[8].toInt() and 0xff
        val payloadOffset = PES_HEADER_SIZE + optionalHeaderLength
        if (payloadOffset > pes.size) throw IOException("Truncated MPEG-TS PES header")
        val declaredLength = unsignedShort(pes, 4)
        val packetEnd = if (declaredLength == 0) {
            pes.size
        } else {
            val declaredEnd = PES_PREFIX_SIZE + declaredLength
            if (pes.size < declaredEnd) throw IOException("Truncated MPEG-TS PES payload")
            declaredEnd
        }
        if (payloadOffset > packetEnd) throw IOException("Invalid MPEG-TS PES payload offset")
        return pes.copyOfRange(payloadOffset, packetEnd)
    }

    private fun unsignedShort(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or
            (data[offset + 1].toInt() and 0xff)

    companion object {
        private const val PES_PREFIX_SIZE = 6
        private const val PES_HEADER_SIZE = 9
        private const val MAX_PES_BYTES = 4 * 1024 * 1024
        private const val UNBOUNDED_SIZE = -1
    }
}

private class AdtsStreamParser(
    private val onFormat: (sampleRate: Int, channelCount: Int) -> Unit,
    private val onFrame: (ByteArray) -> Unit,
) {
    private var buffered = ByteArray(0)
    private var configuredFormat: Pair<Int, Int>? = null

    fun consume(bytes: ByteArray) {
        if (buffered.size + bytes.size > MAX_BUFFER_BYTES) {
            reset()
            throw IOException("AAC buffer exceeds $MAX_BUFFER_BYTES bytes")
        }
        buffered += bytes
        while (true) {
            val syncOffset = findSync(buffered)
            if (syncOffset < 0) {
                buffered = buffered.takeLast(MAX_SYNC_PREFIX_BYTES).toByteArray()
                return
            }
            if (syncOffset > 0) buffered = buffered.copyOfRange(syncOffset, buffered.size)
            if (buffered.size < MIN_HEADER_SIZE) return
            val header = parseHeader(buffered) ?: run {
                buffered = buffered.copyOfRange(1, buffered.size)
                continue
            }
            if (buffered.size < header.frameLength) return
            val format = header.sampleRate to header.channelCount
            if (configuredFormat != format) {
                configuredFormat = format
                onFormat(header.sampleRate, header.channelCount)
            }
            onFrame(buffered.copyOfRange(0, header.frameLength))
            buffered = buffered.copyOfRange(header.frameLength, buffered.size)
        }
    }

    fun reset() {
        buffered = ByteArray(0)
        configuredFormat = null
    }

    private fun findSync(bytes: ByteArray): Int {
        for (index in 0 until bytes.size - 1) {
            if (bytes[index].toInt() and 0xff == 0xff &&
                bytes[index + 1].toInt() and 0xf6 == 0xf0
            ) {
                return index
            }
        }
        return -1
    }

    private fun parseHeader(bytes: ByteArray): Header? {
        val frequencyIndex = bytes[2].toInt() ushr 2 and 0x0f
        val sampleRate = SAMPLE_RATES.getOrNull(frequencyIndex)?.takeIf { it > 0 } ?: return null
        val channelCount =
            ((bytes[2].toInt() and 0x01) shl 2) or (bytes[3].toInt() ushr 6 and 0x03)
        if (channelCount == 0) return null
        val frameLength =
            ((bytes[3].toInt() and 0x03) shl 11) or
                ((bytes[4].toInt() and 0xff) shl 3) or
                (bytes[5].toInt() ushr 5 and 0x07)
        val protectionAbsent = bytes[1].toInt() and 0x01 != 0
        val headerLength = if (protectionAbsent) 7 else 9
        if (frameLength < headerLength || frameLength > MAX_ADTS_FRAME_SIZE) return null
        return Header(frameLength, sampleRate, channelCount)
    }

    private data class Header(
        val frameLength: Int,
        val sampleRate: Int,
        val channelCount: Int,
    )

    companion object {
        private val SAMPLE_RATES = intArrayOf(
            96_000,
            88_200,
            64_000,
            48_000,
            44_100,
            32_000,
            24_000,
            22_050,
            16_000,
            12_000,
            11_025,
            8_000,
            7_350,
        )
        private const val MIN_HEADER_SIZE = 7
        private const val MAX_ADTS_FRAME_SIZE = 8191
        private const val MAX_BUFFER_BYTES = 256 * 1024
        private const val MAX_SYNC_PREFIX_BYTES = 2
    }
}

internal object H264SpsParser {
    fun containsIdr(annexB: ByteArray): Boolean =
        splitNalUnits(annexB).any { nal ->
            nal.isNotEmpty() && nal[0].toInt() and 0x1f == 5
        }

    fun dimensions(annexB: ByteArray): Pair<Int, Int>? {
        for (nal in splitNalUnits(annexB)) {
            if (nal.isEmpty() || nal[0].toInt() and 0x1f != SPS_NAL_TYPE) continue
            return runCatching { parseSps(nal.copyOfRange(1, nal.size)) }.getOrNull()
        }
        return null
    }

    private fun splitNalUnits(data: ByteArray): List<ByteArray> {
        val starts = mutableListOf<Pair<Int, Int>>()
        var index = 0
        while (index + 2 < data.size) {
            val startCodeLength = when {
                data[index] == 0.toByte() &&
                    data[index + 1] == 0.toByte() &&
                    data[index + 2] == 1.toByte() -> 3
                index + 3 < data.size &&
                    data[index] == 0.toByte() &&
                    data[index + 1] == 0.toByte() &&
                    data[index + 2] == 0.toByte() &&
                    data[index + 3] == 1.toByte() -> 4
                else -> 0
            }
            if (startCodeLength > 0) {
                starts += index to startCodeLength
                index += startCodeLength
            } else {
                index++
            }
        }
        return starts.mapIndexedNotNull { position, (start, prefixLength) ->
            val end = starts.getOrNull(position + 1)?.first ?: data.size
            val nalStart = start + prefixLength
            if (nalStart < end) data.copyOfRange(nalStart, end) else null
        }
    }

    private fun parseSps(escapedRbsp: ByteArray): Pair<Int, Int> {
        val bits = BitReader(removeEmulationPrevention(escapedRbsp))
        val profileIdc = bits.readBits(8)
        bits.skipBits(8)
        bits.skipBits(8)
        bits.readUnsignedExpGolomb()

        var chromaFormatIdc = 1
        var separateColourPlane = false
        if (profileIdc in HIGH_PROFILES) {
            chromaFormatIdc = bits.readUnsignedExpGolomb()
            if (chromaFormatIdc !in 0..3) throw IOException("Invalid H.264 chroma format")
            if (chromaFormatIdc == 3) separateColourPlane = bits.readBit()
            bits.readUnsignedExpGolomb()
            bits.readUnsignedExpGolomb()
            bits.skipBits(1)
            if (bits.readBit()) {
                val scalingListCount = if (chromaFormatIdc == 3) 12 else 8
                repeat(scalingListCount) { index ->
                    if (bits.readBit()) skipScalingList(bits, if (index < 6) 16 else 64)
                }
            }
        }

        bits.readUnsignedExpGolomb()
        when (bits.readUnsignedExpGolomb()) {
            0 -> bits.readUnsignedExpGolomb()
            1 -> {
                bits.skipBits(1)
                bits.readSignedExpGolomb()
                bits.readSignedExpGolomb()
                repeat(bits.readUnsignedExpGolomb()) { bits.readSignedExpGolomb() }
            }
        }
        bits.readUnsignedExpGolomb()
        bits.skipBits(1)
        val widthInMacroblocks = bits.readUnsignedExpGolomb() + 1
        val heightInMapUnits = bits.readUnsignedExpGolomb() + 1
        val frameMacroblocksOnly = bits.readBit()
        if (!frameMacroblocksOnly) bits.skipBits(1)
        bits.skipBits(1)

        var cropLeft = 0
        var cropRight = 0
        var cropTop = 0
        var cropBottom = 0
        if (bits.readBit()) {
            cropLeft = bits.readUnsignedExpGolomb()
            cropRight = bits.readUnsignedExpGolomb()
            cropTop = bits.readUnsignedExpGolomb()
            cropBottom = bits.readUnsignedExpGolomb()
        }

        val chromaArrayType = if (separateColourPlane) 0 else chromaFormatIdc
        val subWidthC = if (chromaArrayType == 1 || chromaArrayType == 2) 2 else 1
        val subHeightC = if (chromaArrayType == 1) 2 else 1
        val cropUnitX = if (chromaArrayType == 0) 1 else subWidthC
        val cropUnitY =
            if (chromaArrayType == 0) (if (frameMacroblocksOnly) 1 else 2)
            else subHeightC * (if (frameMacroblocksOnly) 1 else 2)
        val width = widthInMacroblocks * 16 - (cropLeft + cropRight) * cropUnitX
        val height =
            heightInMapUnits * 16 * (if (frameMacroblocksOnly) 1 else 2) -
                (cropTop + cropBottom) * cropUnitY
        if (width <= 0 || height <= 0) throw IOException("Invalid H.264 SPS dimensions")
        return width to height
    }

    private fun skipScalingList(bits: BitReader, size: Int) {
        var lastScale = 8
        var nextScale = 8
        repeat(size) {
            if (nextScale != 0) {
                nextScale = (lastScale + bits.readSignedExpGolomb() + 256) % 256
            }
            if (nextScale != 0) lastScale = nextScale
        }
    }

    private fun removeEmulationPrevention(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(bytes.size)
        var zeroCount = 0
        bytes.forEach { value ->
            val unsigned = value.toInt() and 0xff
            if (zeroCount >= 2 && unsigned == 0x03) {
                zeroCount = 0
            } else {
                output.write(unsigned)
                zeroCount = if (unsigned == 0) zeroCount + 1 else 0
            }
        }
        return output.toByteArray()
    }

    private class BitReader(
        private val data: ByteArray,
    ) {
        private var bitOffset = 0

        fun readBit(): Boolean = readBits(1) != 0

        fun skipBits(count: Int) {
            requireAvailable(count)
            bitOffset += count
        }

        fun readBits(count: Int): Int {
            require(count in 0..31)
            requireAvailable(count)
            var value = 0
            repeat(count) {
                val byte = data[bitOffset ushr 3].toInt() and 0xff
                value = value shl 1 or (byte ushr (7 - (bitOffset and 7)) and 1)
                bitOffset++
            }
            return value
        }

        fun readUnsignedExpGolomb(): Int {
            var leadingZeros = 0
            while (!readBit()) {
                leadingZeros++
                if (leadingZeros > MAX_EXP_GOLOMB_BITS) {
                    throw IOException("Invalid H.264 Exp-Golomb value")
                }
            }
            return if (leadingZeros == 0) 0
            else (1 shl leadingZeros) - 1 + readBits(leadingZeros)
        }

        fun readSignedExpGolomb(): Int {
            val code = readUnsignedExpGolomb()
            return if (code and 1 == 0) -(code / 2) else (code + 1) / 2
        }

        private fun requireAvailable(count: Int) {
            if (count < 0 || bitOffset + count > data.size * 8) {
                throw EOFException("Truncated H.264 SPS")
            }
        }
    }

    private const val SPS_NAL_TYPE = 7
    private const val MAX_EXP_GOLOMB_BITS = 30
    private val HIGH_PROFILES = setOf(44, 83, 86, 100, 110, 118, 122, 128, 134, 135, 138, 139, 244)
}
