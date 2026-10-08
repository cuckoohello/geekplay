package com.shilapi.xcertplay.airplay

import android.os.Process
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

enum class AudioCodecKind { AAC_LC, OPUS, LPCM }

data class AudioFormat(
    val codec: AudioCodecKind,
    val sampleRate: Int,
    val channels: Int,
    val payloadType: Int,
    val audioType: String = "media",
)

/**
 * Binds the RTP data and RTCP control UDP ports for one CarPlay audio stream.
 *
 * Wire layout follows LIVI `livi_audio_stream`: one RTP packet per datagram, a 12-byte header,
 * ciphertext, a 16-byte tag, then an 8-byte little-endian nonce. The header's last eight bytes
 * (timestamp + SSRC) are the AEAD associated data.
 */
class AudioStream(
    key: ByteArray,
    private val streamType: Int = -1,
    private val capturePackets: Boolean = true,
    private val report: (String) -> Unit = {},
) : Closeable {
    interface Listener {
        fun onStarted(firstSample: Int) {}
        fun onPayload(payload: ByteArray, sample: Int) {}
        fun onPacket(
            wire: ByteArray,
            rtp: ByteArray?,
            sample: Int?,
            error: Throwable?,
        ) {}
    }

    private val closed = AtomicBoolean(false)
    private val shortPacketLogged = AtomicBoolean(false)
    private val authenticationFailureLogged = AtomicBoolean(false)
    private val opener = Chacha20Poly1305Opener(key)
    private val nonce = ByteArray(12)
    private var dataSocket: DatagramSocket? = null
    private var controlSocket: DatagramSocket? = null
    private var dataThread: Thread? = null
    private var controlThread: Thread? = null
    private var started = false

    fun listen(listener: Listener): Pair<Int, Int> {
        val data = bindAnyPort()
        dataSocket = data
        val control = try { bindAnyPort() } catch (error: Exception) {
            close()
            throw error
        }
        controlSocket = control
        dataThread = Thread({ runData(data, listener) }, "airplay-audio-rx").apply {
            isDaemon = true
            start()
        }
        controlThread = Thread({ runControl(control) }, "airplay-rtcp-rx").apply {
            isDaemon = true
            start()
        }
        return data.localPort to control.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        dataSocket?.close()
        controlSocket?.close()
        dataThread?.interrupt()
        controlThread?.interrupt()
    }

    private fun runData(socket: DatagramSocket, listener: Listener) {
        val buffer = ByteArray(DATAGRAM_BYTES)
        val packet = DatagramPacket(buffer, buffer.size)
        val stats = StreamReceiveStats("audio type=$streamType", report)
        try {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            while (!closed.get()) {
                packet.length = buffer.size
                stats.reading()
                try {
                    socket.receive(packet)
                } catch (_: Exception) {
                    if (closed.get()) return else continue
                }
                stats.received(
                    packet.length,
                    if (packet.length >= RTP_HEADER_LEN)
                        ((buffer[2].toInt() and 0xff) shl 8) or (buffer[3].toInt() and 0xff) else null,
                    if (packet.length >= RTP_HEADER_LEN) readU32Be(buffer, 4) else null,
                )
                try {
                    processPacket(buffer, packet.length, listener)
                } finally {
                    stats.processed()
                }
            }
        } finally {
            stats.flush(ended = true)
        }
    }

    private fun processPacket(wire: ByteArray, wireLength: Int, listener: Listener) {
        if (wireLength < RTP_HEADER_LEN + TAIL_LEN) {
            if (shortPacketLogged.compareAndSet(false, true)) {
                android.util.Log.w(TAG, "audio stream type=$streamType short packet bytes=$wireLength")
            }
            if (capturePackets) {
                listener.onPacket(
                    wire.copyOf(wireLength),
                    null,
                    null,
                    IOException("audio packet shorter than RTP header plus tail"),
                )
            }
            return
        }
        val sealedEnd = wireLength - NONCE_LEN
        wire.copyInto(nonce, 4, sealedEnd, wireLength)
        val sample = readU32Be(wire, 4)
        val payload = try {
            opener.open(
                nonce = nonce,
                input = wire,
                inputOffset = RTP_HEADER_LEN,
                inputLength = sealedEnd - RTP_HEADER_LEN,
                aad = wire,
                aadOffset = 4,
                aadLength = RTP_HEADER_LEN - 4,
            )
        } catch (error: Exception) {
            if (authenticationFailureLogged.compareAndSet(false, true)) {
                android.util.Log.w(TAG, "audio stream type=$streamType decrypt failure bytes=$wireLength", error)
            }
            if (capturePackets) {
                listener.onPacket(wire.copyOf(wireLength), null, sample, error)
            }
            return
        }
        if (capturePackets) {
            val rtp = ByteArray(RTP_HEADER_LEN + payload.size)
            wire.copyInto(rtp, 0, 0, RTP_HEADER_LEN)
            payload.copyInto(rtp, RTP_HEADER_LEN)
            listener.onPacket(wire.copyOf(wireLength), rtp, sample, null)
        }
        if (!started) {
            started = true
            listener.onStarted(sample)
        }
        listener.onPayload(payload, sample)
    }

    private fun runControl(socket: DatagramSocket) {
        val buffer = ByteArray(DATAGRAM_BYTES)
        while (!closed.get()) {
            try {
                socket.receive(DatagramPacket(buffer, buffer.size))
            } catch (_: Exception) {
                if (closed.get()) return
            }
        }
    }

    private fun bindAnyPort(): DatagramSocket {
        val socket = DatagramSocket(null)
        try {
            socket.reuseAddress = true
            socket.receiveBufferSize = 512 * 1024
            socket.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
            return socket
        } catch (error: Exception) {
            socket.close()
            throw error
        }
    }

    private fun readU32Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 24) or
            ((source[offset + 1].toInt() and 0xff) shl 16) or
            ((source[offset + 2].toInt() and 0xff) shl 8) or
            (source[offset + 3].toInt() and 0xff)

    private companion object {
        const val TAG = "xcertplay-usb"
        const val DATAGRAM_BYTES = 4_096
        const val RTP_HEADER_LEN = 12
        const val TAG_LEN = 16
        const val NONCE_LEN = 8
        const val TAIL_LEN = TAG_LEN + NONCE_LEN
    }
}

/** Maps the phone's negotiated audioFormat bits to a decode/render format. */
object AudioStreamCodec {
    fun fromFormatBits(bits: Long, payloadType: Int, audioType: String = "media"): AudioFormat {
        val isAacLc = (bits and (AAC_LC_44K_STEREO or AAC_LC_48K_STEREO)) != 0L
        val isOpus = (bits and OPUS_MONO) != 0L
        val pcm = PCM_FORMAT[bits]
        return when {
            isOpus -> AudioFormat(AudioCodecKind.OPUS, 48_000, 1, payloadType, audioType)
            isAacLc -> AudioFormat(
                AudioCodecKind.AAC_LC,
                if ((bits and AAC_LC_48K_STEREO) != 0L) 48_000 else 44_100,
                2,
                payloadType,
                audioType,
            )
            pcm != null -> AudioFormat(AudioCodecKind.LPCM, pcm.first, pcm.second, payloadType, audioType)
            else -> AudioFormat(AudioCodecKind.LPCM, 44_100, 2, payloadType, audioType)
        }
    }

    private const val AAC_LC_44K_STEREO = 0x400000L
    private const val AAC_LC_48K_STEREO = 0x800000L
    private const val OPUS_MONO = 0x10000000L or 0x20000000L or 0x40000000L

    private val PCM_FORMAT = mapOf(
        0x4L to (8_000 to 1),
        0x8L to (8_000 to 2),
        0x10L to (16_000 to 1),
        0x20L to (16_000 to 2),
        0x40L to (24_000 to 1),
        0x80L to (24_000 to 2),
        0x100L to (32_000 to 1),
        0x200L to (32_000 to 2),
        0x400L to (44_100 to 1),
        0x800L to (44_100 to 2),
        0x4000L to (48_000 to 1),
        0x8000L to (48_000 to 2),
    )
}
