package com.shilapi.xcertplay.androidlink

import android.util.Log
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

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
}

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
                    onFailure = { stopFromRuntime(generation, it) },
                )
                mediaReceiver = media
                media.start()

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
                    onStopped = { error -> stopFromRuntime(generation, error) },
                )
                rtspSession = rtsp
                rtsp.start()
                true
            } catch (_: Throwable) {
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

    override fun close() {
        synchronized(lifecycleLock) {
            started.set(false)
            ++runGeneration
            closeResources()
        }
    }

    private fun stopFromRuntime(generation: Int, error: Throwable?) {
        if (error != null) Log.w(TAG, "ICCOA display transport stopped", error)
        val currentListener = synchronized(lifecycleLock) {
            if (!isActiveRun(generation)) return
            started.set(false)
            ++runGeneration
            val target = listener
            closeResources()
            target
        }
        currentListener?.onProjectionStopped()
    }

    private fun forwardingListener(generation: Int) = object : AndroidLinkProjectionListener {
        override fun onVideoConfigured(mimeType: String, width: Int, height: Int) {
            listenerFor(generation)?.onVideoConfigured(mimeType, width, height)
        }

        override fun onVideoData(data: ByteArray) {
            listenerFor(generation)?.onVideoData(data)
        }

        override fun onAudioConfigured(mimeType: String, sampleRate: Int, channelCount: Int) {
            listenerFor(generation)?.onAudioConfigured(mimeType, sampleRate, channelCount)
        }

        override fun onAudioData(audioType: Int, data: ByteArray) {
            listenerFor(generation)?.onAudioData(audioType, data)
        }

        override fun onProjectionStopped() = Unit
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
