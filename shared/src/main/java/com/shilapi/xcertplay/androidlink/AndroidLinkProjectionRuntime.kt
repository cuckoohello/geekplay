package com.shilapi.xcertplay.androidlink

import com.ucarsink.sink.natives.SinkNative
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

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

class NativeAndroidLinkProjectionRuntime : AndroidLinkProjectionRuntime, SinkNative.Listener {
    private val started = AtomicBoolean(false)
    @Volatile private var listener: AndroidLinkProjectionListener? = null
    @Volatile private var sessionKey: ByteArray? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var uibcEncryptionConfigured = false
    @Volatile private var uibcEncrypted = false

    override fun start(
        display: AndroidLinkDisplayConfig,
        sessionKey: ByteArray,
        listener: AndroidLinkProjectionListener,
    ): Boolean {
        if (!SinkNative.isAvailable()) return false
        if (!started.compareAndSet(false, true)) return true
        this.listener = listener
        this.sessionKey = sessionKey.copyOf()
        SinkNative.setListener(this)
        val accepted = try {
            SinkNative.start(
                LOOPBACK_ADDRESS,
                AoaSocketMultiplexer.RTSP_PORT,
                display.width,
                display.height,
                display.densityDpi,
                display.fps,
            )
        } catch (_: LinkageError) {
            false
        }
        if (!accepted) close()
        return accepted
    }

    override fun sendTouch(
        action: Int,
        displayWidth: Int,
        displayHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        pointers: List<AndroidLinkTouchPoint>,
    ): Boolean {
        val id = sessionId ?: return false
        if (
            !uibcEncryptionConfigured ||
            displayWidth <= 0 ||
            displayHeight <= 0 ||
            sourceWidth <= 0 ||
            sourceHeight <= 0
        ) {
            return false
        }
        val payload = JSONObject().apply {
            put("type", 1)
            put("action", action)
            put("width", displayWidth)
            put("height", displayHeight)
            put("count", pointers.size)
            pointers.forEachIndexed { index, pointer ->
                put("trackID$index", pointer.id)
                put("x$index", pointer.x.coerceIn(0, displayWidth) * sourceWidth / displayWidth)
                put("y$index", pointer.y.coerceIn(0, displayHeight) * sourceHeight / displayHeight)
            }
        }.toString().toByteArray(Charsets.UTF_8)
        val wirePayload = if (uibcEncrypted) {
            val key = sessionKey ?: return false
            UCarAesGcm.encrypt(key, payload)
        } else {
            payload
        }
        return SinkNative.onUibcEvent(id, wirePayload)
    }

    override fun onAudioData(sessionId: String, audioType: Int, length: Int, data: ByteArray) {
        if (!isCurrent(sessionId)) return
        listener?.onAudioData(audioType, data.copyOf(minOf(length, data.size)))
    }

    override fun onVideoData(sessionId: String, videoType: Int, length: Int, data: ByteArray) {
        if (!isCurrent(sessionId)) return
        listener?.onVideoData(data.copyOf(minOf(length, data.size)))
    }

    override fun onAudioConfigured(
        sessionId: String,
        mimeType: String,
        sampleRate: Int,
        channelCount: Int,
    ) {
        rememberSession(sessionId)
        listener?.onAudioConfigured(mimeType, sampleRate, channelCount)
    }

    override fun onVideoConfigured(
        sessionId: String,
        mimeType: String,
        width: Int,
        height: Int,
    ) {
        rememberSession(sessionId)
        listener?.onVideoConfigured(mimeType, width, height)
    }

    override fun onUibcEncryptionConfigured(sessionId: String, enabled: Boolean) {
        rememberSession(sessionId)
        uibcEncrypted = enabled
        uibcEncryptionConfigured = true
    }

    override fun onStopped(sessionId: String) {
        if (!isCurrent(sessionId)) return
        listener?.onProjectionStopped()
    }

    override fun close() {
        val wasStarted = started.getAndSet(false)
        val id = sessionId
        sessionId = null
        uibcEncryptionConfigured = false
        uibcEncrypted = false
        sessionKey?.fill(0)
        sessionKey = null
        listener = null
        SinkNative.setListener(null)
        if (wasStarted && id != null && SinkNative.isAvailable()) {
            runCatching { SinkNative.stop(id) }
        }
    }

    private fun rememberSession(id: String) {
        if (sessionId == null) sessionId = id
    }

    private fun isCurrent(id: String): Boolean =
        started.get() && (sessionId == null || sessionId == id)

    companion object {
        private const val LOOPBACK_ADDRESS = "127.0.0.1"
    }
}
