package com.shilapi.xcertplay.androidlink

import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class AndroidLinkDisplayConfig(
    val width: Int,
    val height: Int,
    val densityDpi: Int,
    val fps: Int = 30,
)

interface AndroidLinkProjectionListener {
    fun onVideoConfigured(mimeType: String, width: Int, height: Int)
    fun onVideoData(data: ByteArray)
    fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int)
    fun onAudioData(audioType: Int, data: ByteArray)
    fun onProjectionStopped()
    fun onProjectionFailed(failure: AndroidLinkProjectionFailure) {
        onProjectionStopped()
    }
}

data class AndroidLinkProjectionFailure(
    val code: AndroidLinkFailureCode,
    val error: Throwable,
)

interface AndroidLinkProjectionRuntime : Closeable {
    fun start(
        display: AndroidLinkDisplayConfig,
        sessionKey: ByteArray,
        listener: AndroidLinkProjectionListener,
    ): Boolean

    fun sendTouch(
        action: Int,
        displayWidth: Int,
        displayHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        pointers: List<AndroidLinkTouchPoint>,
    ): Boolean

    fun startupFailure(): AndroidLinkProjectionFailure? = null

    fun diagnosticDetail(): String? = null
}

data class AndroidLinkTouchPoint(
    val id: Int,
    val x: Int,
    val y: Int,
)

class WiredAndroidLinkProjectionRuntime(
    private val host: String = LOOPBACK_ADDRESS,
    private val rtspPort: Int = AoaSocketMultiplexer.RTSP_PORT,
    private val rtpPort: Int = AoaSocketMultiplexer.RTP_PORT,
) : AndroidLinkProjectionRuntime {
    private val started = AtomicBoolean(false)
    private val lifecycleLock = Any()
    @Volatile private var listener: AndroidLinkProjectionListener? = null
    @Volatile private var sessionKey: ByteArray? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var uibcEncryptionConfigured = false
    @Volatile private var uibcEncrypted = false
    @Volatile private var negotiatedUibcPort: Int? = null
    @Volatile private var lastStartupFailure: AndroidLinkProjectionFailure? = null
    @Volatile private var rtspStage: WiredIccoaRtspStage? = null
    @Volatile private var rtpConnected = false
    @Volatile private var videoConfigured = false
    private val rtpPacketCount = AtomicInteger(0)
    private val transportStreamPayloadCount = AtomicInteger(0)
    private val videoUnitCount = AtomicInteger(0)
    private var mediaReceiver: WiredIccoaMediaReceiver? = null
    private var rtspSession: WiredIccoaRtspSession? = null
    private var uibcClient: WiredIccoaUibcClient? = null
    private var runGeneration = 0

    override fun start(
        display: AndroidLinkDisplayConfig,
        sessionKey: ByteArray,
        listener: AndroidLinkProjectionListener,
    ): Boolean {
        if (sessionKey.size != ICCOA_SESSION_KEY_SIZE) return false
        return synchronized(lifecycleLock) {
            if (started.get()) return@synchronized true
            started.set(true)
            val generation = ++runGeneration
            try {
                resetDiagnostics()
                this.listener = listener
                this.sessionKey = sessionKey.copyOf()

                val uibc = WiredIccoaUibcClient(
                    host = host,
                    onConnected = {
                        synchronized(lifecycleLock) {
                            if (isActiveRun(generation)) uibcEncryptionConfigured = true
                        }
                    },
                    onFailure = { error ->
                        Log.w(TAG, "ICCOA UIBC channel failed: ${error.message}")
                    },
                )
                uibcClient = uibc

                val media = WiredIccoaMediaReceiver(
                    port = rtpPort,
                    listener = forwardingListener(generation),
                    onFailure = {
                        stopFromRuntime(
                            generation,
                            AndroidLinkProjectionFailure(
                                AndroidLinkFailureCode.RTP_STREAM_FAILED,
                                it,
                            ),
                        )
                    },
                    onConnected = {
                        if (isActiveRun(generation)) rtpConnected = true
                    },
                    onRtpPacket = {
                        if (isActiveRun(generation)) rtpPacketCount.incrementAndGet()
                    },
                    onTransportStreamPayload = {
                        if (isActiveRun(generation)) {
                            transportStreamPayloadCount.incrementAndGet()
                        }
                    },
                )
                mediaReceiver = media
                try {
                    media.start()
                } catch (error: Throwable) {
                    throw ProjectionStartupException(
                        AndroidLinkFailureCode.RTP_LISTEN_FAILED,
                        "Could not listen for the ICCOA RTP channel on port $rtpPort",
                        error,
                    )
                }

                val rtsp = WiredIccoaRtspSession(
                    host = host,
                    port = rtspPort,
                    rtpPort = media.localPort,
                    display = display,
                    onUibcNegotiated = { port, encrypted ->
                        synchronized(lifecycleLock) {
                            if (isActiveRun(generation)) {
                                negotiatedUibcPort = port
                                uibcEncrypted = encrypted
                                uibc.start(port)
                            }
                        }
                    },
                    onSessionReady = { id ->
                        synchronized(lifecycleLock) {
                            if (isActiveRun(generation)) sessionId = id
                        }
                    },
                    onStopped = { error ->
                        stopFromRuntime(
                            generation,
                            rtspFailure(rtspStage, error),
                        )
                    },
                    onStageChanged = { stage ->
                        if (isActiveRun(generation)) rtspStage = stage
                    },
                )
                rtspSession = rtsp
                rtsp.start()
                true
            } catch (error: Throwable) {
                lastStartupFailure = when (error) {
                    is ProjectionStartupException ->
                        AndroidLinkProjectionFailure(error.code, error)
                    else -> AndroidLinkProjectionFailure(
                        AndroidLinkFailureCode.RTSP_START_FAILED,
                        error,
                    )
                }
                started.set(false)
                ++runGeneration
                closeResources()
                false
            }
        }
    }

    override fun sendTouch(
        action: Int,
        displayWidth: Int,
        displayHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        pointers: List<AndroidLinkTouchPoint>,
    ): Boolean {
        if (
            !started.get() ||
            !uibcEncryptionConfigured ||
            sessionId == null ||
            negotiatedUibcPort == null ||
            displayWidth <= 0 ||
            displayHeight <= 0 ||
            sourceWidth <= 0 ||
            sourceHeight <= 0
        ) {
            return false
        }
        val payload = AndroidLinkUibcCodec.encodeTouch(
            action = action,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            pointers = pointers,
        )
        val wirePayload = if (uibcEncrypted) {
            val key = sessionKey ?: return false
            UCarAesGcm.encrypt(key, payload)
        } else {
            payload
        }
        return uibcClient?.send(wirePayload) == true
    }

    override fun startupFailure(): AndroidLinkProjectionFailure? = lastStartupFailure

    override fun diagnosticDetail(): String =
        "rtsp=${rtspStage?.name ?: "NOT_STARTED"} " +
            "rtpConnected=$rtpConnected " +
            "rtpPackets=${rtpPacketCount.get()} " +
            "tsPayloads=${transportStreamPayloadCount.get()} " +
            "videoConfigured=$videoConfigured " +
            "videoUnits=${videoUnitCount.get()}"

    override fun close() {
        synchronized(lifecycleLock) {
            started.set(false)
            ++runGeneration
            closeResources()
        }
    }

    private fun stopFromRuntime(
        generation: Int,
        failure: AndroidLinkProjectionFailure,
    ) {
        Log.w(TAG, "ICCOA display transport stopped code=${failure.code.value}", failure.error)
        val currentListener = synchronized(lifecycleLock) {
            if (!isActiveRun(generation)) return
            started.set(false)
            ++runGeneration
            val target = listener
            closeResources()
            target
        }
        currentListener?.onProjectionFailed(failure)
    }

    private fun forwardingListener(generation: Int) = object : AndroidLinkProjectionListener {
        override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
            val target = listenerFor(generation) ?: return
            videoConfigured = true
            target.onVideoConfigured(mimeType, width, height)
        }

        override fun onVideoData(data: ByteArray) {
            val target = listenerFor(generation) ?: return
            videoUnitCount.incrementAndGet()
            target.onVideoData(data)
        }

        override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) {
            listenerFor(generation)?.onAudioConfigured(mimeType, sampleRate, channelCount)
        }

        override fun onAudioData(audioType: Int, data: ByteArray) {
            listenerFor(generation)?.onAudioData(audioType, data)
        }

        override fun onProjectionStopped() = Unit
    }

    private fun resetDiagnostics() {
        lastStartupFailure = null
        rtspStage = null
        rtpConnected = false
        videoConfigured = false
        rtpPacketCount.set(0)
        transportStreamPayloadCount.set(0)
        videoUnitCount.set(0)
    }

    private fun rtspFailure(
        stage: WiredIccoaRtspStage?,
        error: Throwable?,
    ): AndroidLinkProjectionFailure {
        val code = when (stage) {
            WiredIccoaRtspStage.CONNECTING ->
                AndroidLinkFailureCode.RTSP_CONNECT_FAILED
            WiredIccoaRtspStage.SETUP_TRIGGER_ACKNOWLEDGED,
            WiredIccoaRtspStage.SETUP_REQUEST ->
                AndroidLinkFailureCode.RTSP_SETUP_FAILED
            WiredIccoaRtspStage.PLAY_REQUEST,
            WiredIccoaRtspStage.PLAYING ->
                AndroidLinkFailureCode.RTSP_PLAY_FAILED
            else ->
                AndroidLinkFailureCode.RTSP_NEGOTIATION_FAILED
        }
        return AndroidLinkProjectionFailure(
            code,
            error ?: IOException("ICCOA RTSP session ended by the phone"),
        )
    }

    private fun listenerFor(generation: Int): AndroidLinkProjectionListener? =
        synchronized(lifecycleLock) {
            listener.takeIf { isActiveRun(generation) }
        }

    private fun isActiveRun(generation: Int): Boolean =
        started.get() && generation == runGeneration

    private fun closeResources() {
        runCatching { rtspSession?.close() }
        rtspSession = null
        runCatching { mediaReceiver?.close() }
        mediaReceiver = null
        runCatching { uibcClient?.close() }
        uibcClient = null
        sessionId = null
        negotiatedUibcPort = null
        uibcEncryptionConfigured = false
        uibcEncrypted = false
        sessionKey?.fill(0)
        sessionKey = null
        listener = null
    }

    companion object {
        private const val TAG = "android-link"
        private const val LOOPBACK_ADDRESS = "127.0.0.1"
        private const val ICCOA_SESSION_KEY_SIZE = 16
    }

    private class ProjectionStartupException(
        val code: AndroidLinkFailureCode,
        message: String,
        cause: Throwable,
    ) : IOException(message, cause)
}

internal object AndroidLinkUibcCodec {
    fun encodeTouch(
        action: Int,
        displayWidth: Int,
        displayHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        pointers: List<AndroidLinkTouchPoint>,
    ): ByteArray = buildString {
        append("""{"type":1,"action":""")
        append(action)
        append(""","width":""")
        append(displayWidth)
        append(""","height":""")
        append(displayHeight)
        append(""","count":""")
        append(pointers.size)
        pointers.forEachIndexed { index, pointer ->
            append(""","trackID""")
            append(index)
            append("\":")
            append(pointer.id)
            append(""","x""")
            append(index)
            append("\":")
            append(scaleCoordinate(pointer.x, displayWidth, sourceWidth))
            append(""","y""")
            append(index)
            append("\":")
            append(scaleCoordinate(pointer.y, displayHeight, sourceHeight))
        }
        append('}')
    }.toByteArray(Charsets.UTF_8)

    private fun scaleCoordinate(value: Int, displaySize: Int, sourceSize: Int): Int =
        (value.coerceIn(0, displaySize).toLong() * sourceSize / displaySize).toInt()
}
