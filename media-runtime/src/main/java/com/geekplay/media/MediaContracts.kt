package com.geekplay.media

import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

enum class VideoCodec {
    H264,
    H265,
}

enum class AudioCodecKind {
    AAC_LC,
    OPUS,
    LPCM,
}

data class AudioFormat(
    val codec: AudioCodecKind,
    val sampleRate: Int,
    val channels: Int,
    val payloadType: Int,
    val audioType: String = "media",
)

/**
 * Exclusive ownership of one decoded audio access unit.
 */
class AudioPayload internal constructor(
    val storage: ByteArray,
    private val recycle: (AudioPayload) -> Unit,
) : Closeable {
    private val released = AtomicBoolean(true)

    var length: Int = 0
        private set

    val bytes: ByteArray
        get() {
            check(!released.get()) { "Audio payload was already released" }
            return storage
        }

    internal fun acquire(): AudioPayload {
        check(released.compareAndSet(true, false)) { "Audio payload acquired twice" }
        length = 0
        return this
    }

    fun complete(length: Int) {
        check(!released.get())
        require(length in 0..storage.size)
        this.length = length
    }

    override fun close() {
        check(released.compareAndSet(false, true)) { "Audio payload released twice" }
        length = 0
        recycle(this)
    }
}

/** One stream owns one bounded pool; exhaustion is an ownership invariant violation. */
class AudioPayloadPool(
    capacity: Int,
    payloadCapacity: Int,
) {
    private val free = ArrayBlockingQueue<AudioPayload>(capacity)

    init {
        require(capacity > 0)
        require(payloadCapacity > 0)
        repeat(capacity) {
            free.add(AudioPayload(ByteArray(payloadCapacity), free::add))
        }
    }

    fun acquire(): AudioPayload =
        checkNotNull(free.poll()) { "Audio payload pool exhausted" }.acquire()

    val available: Int
        get() = free.size
}

data class MicrophoneConfig(
    val audioType: String,
    val sampleRate: Int,
    val channels: Int,
    val payloadType: Int,
    val frameMillis: Int,
    val host: InetAddress,
    val port: Int,
    val key: ByteArray,
    val codec: AudioCodecKind = AudioCodecKind.LPCM,
    val bitrate: Int? = null,
    val framesPerPacket: Int? = null,
    /** Opus RTP timestamps follow the negotiated format's clock, not the 48 kHz capture rate. */
    val opusClockRate: Int = 48_000,
) {
    init {
        require(sampleRate > 0 && channels > 0 && frameMillis > 0 && opusClockRate > 0)
        require(framesPerPacket == null || codec == AudioCodecKind.LPCM && framesPerPacket > 0)
    }
    val samplesPerPacket: Int
        get() = framesPerPacket ?: maxOf(1, sampleRate * frameMillis / 1000)

    val rtpSamplesPerPacket: Int
        get() = if (codec == AudioCodecKind.OPUS) opusClockRate * frameMillis / 1000 else samplesPerPacket

    val frameBytes: Int
        get() = samplesPerPacket * channels * 2
}

fun microphoneBindAddress(peer: InetAddress): InetAddress =
    InetAddress.getByName(if (peer is Inet4Address) "0.0.0.0" else "::")

class MicrophoneCounters(
    var sequence: Int = 0,
    var timestamp: Int = 0,
    var nonce: Long = 0,
)

/**
 * Starts one protocol-owned microphone uplink.
 *
 * Android capture/output remains reusable, while encryption and packet framing stay in the
 * protocol vertical. Returning null rejects the negotiated microphone stream.
 */
fun interface MicrophoneUplinkFactory {
    fun start(config: MicrophoneConfig): Closeable?
}

/** Read-only evidence from the media resources of the current session. */
data class ProjectionMediaEvidence(
    val firstFrameMillis: Long? = null,
    val decoderName: String? = null,
    val videoCodec: VideoCodec? = null,
    val recentFrames: Int? = null,
    val mediaObserved: Boolean = false,
    val navigationObserved: Boolean = false,
    val microphoneStarted: Boolean = false,
    val mediaChannel: Int? = null,
    val navigationChannel: Int? = null,
    val navigationFocusHeld: Boolean? = null,
    val mediaUnderruns: Int? = null,
    /** Monotonic time of the first primary frame released to the display, not a parked surface. */
    val firstFrameRenderedAtNanos: Long? = null,
)

/** Semantic rendering seam for projection media streams. */
interface MediaSink {
    fun onVideoCodec(type: Int, codec: VideoCodec) {}
    fun onVideoRecoveryHandler(type: Int, requestKeyFrame: (() -> Boolean)?) {}
    fun onVideoConfig(type: Int, codecData: ByteArray) {}
    fun onVideoFrame(type: Int, payload: VideoPayload) { payload.close() }
    fun onScreenStreamActive(type: Int, active: Boolean) {}
    fun onAudioStarted(type: Int, format: AudioFormat, firstSample: Int) {}
    fun onAudioPayload(type: Int, format: AudioFormat, payload: AudioPayload, sample: Int) {
        payload.close()
    }
    fun onAudioStopped(type: Int) {}
    fun onAudioDuck(ducked: Boolean, params: Map<String, Any?> = emptyMap()) {}
    fun onMicrophoneStarted(type: Int, config: MicrophoneConfig) {}
    fun onMicrophoneStopped(type: Int) {}
    fun onIapMessage(bytes: ByteArray) {}
}
