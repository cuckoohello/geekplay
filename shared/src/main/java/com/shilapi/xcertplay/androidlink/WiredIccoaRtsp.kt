package com.shilapi.xcertplay.androidlink

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class RtspMessage(
    val startLine: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val isResponse: Boolean
        get() = startLine.startsWith("RTSP/")

    val method: String?
        get() = if (isResponse) null else startLine.substringBefore(' ').takeIf { it.isNotEmpty() }

    val statusCode: Int?
        get() = if (!isResponse) null
        else startLine.split(' ', limit = 3).getOrNull(1)?.toIntOrNull()

    fun header(name: String): String? = headers[name.lowercase(Locale.US)]
}

internal enum class WiredIccoaRtspStage {
    CONNECTING,
    WAITING_SOURCE_OPTIONS,
    OPTIONS_EXCHANGE,
    CAPABILITY_EXCHANGE,
    PARAMETER_NEGOTIATION,
    SETUP_TRIGGER_ACKNOWLEDGED,
    SETUP_REQUEST,
    PLAY_REQUEST,
    PLAYING,
}

internal class RtspMessageReader(
    private val input: InputStream,
) {
    fun read(): RtspMessage? {
        val headerBytes = readHeaderBlock() ?: return null
        val headerText = headerBytes.toString(Charsets.US_ASCII)
        val lines = headerText.split(CRLF)
        val startLine = lines.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: throw IOException("Missing RTSP start line")
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            if (line.isEmpty()) return@forEach
            val separator = line.indexOf(':')
            if (separator <= 0) throw IOException("Malformed RTSP header")
            val name = line.substring(0, separator).trim().lowercase(Locale.US)
            val value = line.substring(separator + 1).trim()
            headers[name] = value
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength !in 0..MAX_BODY_BYTES) {
            throw IOException("Invalid RTSP content length $contentLength")
        }
        return RtspMessage(startLine, headers, input.readExactly(contentLength))
    }

    private fun readHeaderBlock(): ByteArray? {
        val output = ByteArrayOutputStream()
        var delimiterState = 0
        while (output.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) {
                if (output.size() == 0) return null
                throw EOFException("Truncated RTSP header")
            }
            output.write(value)
            delimiterState = when {
                delimiterState == 0 && value == '\r'.code -> 1
                delimiterState == 1 && value == '\n'.code -> 2
                delimiterState == 2 && value == '\r'.code -> 3
                delimiterState == 3 && value == '\n'.code -> return output.toByteArray()
                value == '\r'.code -> 1
                else -> 0
            }
        }
        throw IOException("RTSP header exceeds $MAX_HEADER_BYTES bytes")
    }

    private fun InputStream.readExactly(size: Int): ByteArray {
        if (size == 0) return ByteArray(0)
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = read(bytes, offset, size - offset)
            if (count < 0) throw EOFException("Truncated RTSP body")
            offset += count
        }
        return bytes
    }

    companion object {
        private const val CRLF = "\r\n"
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 256 * 1024
    }
}

internal class WiredIccoaRtspSession(
    private val host: String,
    private val port: Int,
    private val rtpPort: Int,
    private val display: AndroidLinkDisplayConfig,
    private val onUibcNegotiated: (port: Int, encrypted: Boolean) -> Unit,
    private val onSessionReady: (sessionId: String) -> Unit,
    private val onStopped: (Throwable?) -> Unit,
    private val onStageChanged: (WiredIccoaRtspStage) -> Unit = {},
) : Closeable {
    private enum class State {
        CONNECTING,
        CONNECTED,
        PAUSED,
        PLAYING,
        STOPPED,
    }

    private enum class PendingRequest {
        OPTIONS,
        SETUP,
        PLAY,
    }

    private val running = AtomicBoolean(false)
    private val stoppedReported = AtomicBoolean(false)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "android-link-rtsp").apply { isDaemon = true }
    }
    private val writeLock = Any()
    private val pendingRequests = mutableMapOf<Int, PendingRequest>()
    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null
    private var state = State.STOPPED
    private var nextCSeq = 1
    private var optionsSent = false
    private var setupSent = false
    private var playbackSessionId: String? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        state = State.CONNECTING
        updateStage(WiredIccoaRtspStage.CONNECTING)
        worker.execute(::runSession)
    }

    override fun close() {
        running.set(false)
        state = State.STOPPED
        runCatching { socket?.close() }
        socket = null
        output = null
        worker.shutdownNow()
    }

    private fun runSession() {
        try {
            val connected = connectWithRetry()
            if (!running.get()) {
                connected.close()
                return
            }
            socket = connected
            output = connected.getOutputStream()
            state = State.CONNECTED
            updateStage(WiredIccoaRtspStage.WAITING_SOURCE_OPTIONS)
            val reader = RtspMessageReader(connected.getInputStream())
            while (running.get()) {
                val message = reader.read() ?: throw EOFException("ICCOA RTSP socket ended")
                if (message.isResponse) handleResponse(message) else handleRequest(message)
            }
        } catch (error: Throwable) {
            if (running.get()) reportStopped(error)
        } finally {
            runCatching { socket?.close() }
            socket = null
            output = null
        }
    }

    private fun connectWithRetry(): Socket {
        var lastFailure: IOException? = null
        repeat(CONNECT_ATTEMPTS) {
            if (!running.get()) throw IOException("ICCOA RTSP session was closed")
            val candidate = Socket()
            try {
                candidate.connect(
                    InetSocketAddress(resolveHost(host), port),
                    CONNECT_TIMEOUT_MILLIS,
                )
                candidate.tcpNoDelay = true
                candidate.sendBufferSize = SOCKET_BUFFER_SIZE
                candidate.receiveBufferSize = SOCKET_BUFFER_SIZE
                return candidate
            } catch (error: IOException) {
                runCatching { candidate.close() }
                lastFailure = error
                Thread.sleep(CONNECT_RETRY_MILLIS)
            }
        }
        throw IOException("Could not connect ICCOA RTSP channel $host:$port", lastFailure)
    }

    private fun handleResponse(message: RtspMessage) {
        val cseq = message.header("cseq")?.toIntOrNull()
            ?: throw IOException("RTSP response is missing CSeq")
        val pending = pendingRequests.remove(cseq) ?: return
        if (message.statusCode != RTSP_OK) {
            throw IOException("ICCOA RTSP $pending failed with ${message.statusCode}")
        }
        when (pending) {
            PendingRequest.OPTIONS -> Unit
            PendingRequest.SETUP -> {
                val sessionHeader = message.header("session")
                    ?: throw IOException("RTSP SETUP response is missing Session")
                playbackSessionId = sessionHeader.substringBefore(';').trim()
                    .takeIf { it.isNotEmpty() }
                    ?: throw IOException("RTSP SETUP response has an empty Session")
                state = State.PAUSED
                onSessionReady(requireNotNull(playbackSessionId))
                updateStage(WiredIccoaRtspStage.PLAY_REQUEST)
                sendPlay()
            }
            PendingRequest.PLAY -> {
                state = State.PLAYING
                updateStage(WiredIccoaRtspStage.PLAYING)
            }
        }
    }

    private fun handleRequest(message: RtspMessage) {
        val requestParts = message.startLine.split(' ', limit = 3)
        val method = requestParts.getOrNull(0).orEmpty()
        val version = requestParts.getOrNull(2).orEmpty()
        val cseq = message.header("cseq")?.toIntOrNull()
        if (cseq == null) {
            sendResponse("400 Bad Request", null)
            return
        }
        if (version != RTSP_VERSION) {
            sendResponse("505 RTSP Version not supported", cseq)
            return
        }
        when (method) {
            "OPTIONS" -> {
                updateStage(WiredIccoaRtspStage.OPTIONS_EXCHANGE)
                sendResponse(
                    status = "200 OK",
                    cseq = cseq,
                    extraHeaders = listOf(
                        "Public" to "org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER",
                    ),
                )
                if (!optionsSent) {
                    optionsSent = true
                    sendOptions()
                }
            }
            "GET_PARAMETER" -> {
                updateStage(WiredIccoaRtspStage.CAPABILITY_EXCHANGE)
                sendCapabilities(cseq, message.body)
            }
            "SET_PARAMETER" -> handleSetParameter(cseq, message.body)
            else -> sendResponse("405 Method Not Allowed", cseq)
        }
    }

    private fun handleSetParameter(cseq: Int, bodyBytes: ByteArray) {
        val body = bodyBytes.toString(Charsets.US_ASCII)
        updateStage(WiredIccoaRtspStage.PARAMETER_NEGOTIATION)
        parameterValue(body, UIBC_CAPABILITY)?.let { capability ->
            val negotiatedPort = PORT_PATTERN.find(capability)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
                ?.takeIf { it in 1..65_535 }
                ?: DEFAULT_UIBC_PORT
            onUibcNegotiated(
                negotiatedPort,
                capability.contains(UIBC_ENCRYPTED, ignoreCase = true),
            )
        }

        when (parameterValue(body, TRIGGER_METHOD)?.trim()?.uppercase(Locale.US)) {
            "SETUP" -> {
                sendResponse("200 OK", cseq)
                updateStage(WiredIccoaRtspStage.SETUP_TRIGGER_ACKNOWLEDGED)
                if (!setupSent) {
                    updateStage(WiredIccoaRtspStage.SETUP_REQUEST)
                    sendSetup()
                }
                return
            }
            "PLAY" -> {
                sendResponse("200 OK", cseq)
                if (playbackSessionId != null) {
                    updateStage(WiredIccoaRtspStage.PLAY_REQUEST)
                    sendPlay()
                }
                return
            }
            "TEARDOWN" -> {
                sendResponse("200 OK", cseq)
                reportStopped(null)
                return
            }
        }
        sendResponse("200 OK", cseq)
    }

    private fun sendOptions() {
        sendRequest(
            pending = PendingRequest.OPTIONS,
            startLine = "OPTIONS * $RTSP_VERSION",
            extraHeaders = listOf("Require" to "org.wfa.wfd1.0"),
        )
    }

    private fun sendCapabilities(cseq: Int, requestedBody: ByteArray) {
        val body = if (state == State.CONNECTED && requestedBody.isNotEmpty()) {
            buildString {
                append("wfd_car_display_mode: mode=0;display=")
                append(display.width)
                append(':')
                append(display.height)
                append(";dpi=")
                append(display.densityDpi)
                append(";fps=")
                append(display.fps)
                append(CRLF)
                append("wfd_video_formats: ")
                append(VIDEO_FORMAT_SPEC)
                append(CRLF)
                append("wfd_audio_codecs: AAC 0000000F 00")
                append(CRLF)
                append("wfd_client_rtp_ports: RTP/AVP/TCP;unicast ")
                append(rtpPort)
                append(" 0 mode=play")
                append(CRLF)
                append(
                    "wfd_uibc_capability: input_category_list=GENERIC;" +
                        "generic_cap_list=Keyboard, Mouse, SingleTouch;" +
                        "hidc_cap_list=none;port=none;uibc_encrypted=true",
                )
                append(CRLF)
            }.toByteArray(Charsets.US_ASCII)
        } else {
            ByteArray(0)
        }
        sendResponse(
            status = "200 OK",
            cseq = cseq,
            extraHeaders = listOf("Content-Type" to "text/parameters"),
            body = body,
        )
    }

    private fun sendSetup() {
        setupSent = true
        sendRequest(
            pending = PendingRequest.SETUP,
            startLine = "SETUP ${streamUri()} $RTSP_VERSION",
            extraHeaders = listOf(
                "Transport" to "RTP/AVP/TCP;unicast;client_port=$rtpPort",
            ),
        )
    }

    private fun sendPlay() {
        val sessionId = playbackSessionId ?: return
        sendRequest(
            pending = PendingRequest.PLAY,
            startLine = "PLAY ${streamUri()} $RTSP_VERSION",
            extraHeaders = listOf("Session" to sessionId),
        )
    }

    private fun sendRequest(
        pending: PendingRequest,
        startLine: String,
        extraHeaders: List<Pair<String, String>>,
    ) {
        val cseq = nextCSeq++
        pendingRequests[cseq] = pending
        sendMessage(startLine, commonHeaders(cseq) + extraHeaders, ByteArray(0))
    }

    private fun sendResponse(
        status: String,
        cseq: Int?,
        extraHeaders: List<Pair<String, String>> = emptyList(),
        body: ByteArray = ByteArray(0),
    ) {
        sendMessage(
            startLine = "$RTSP_VERSION $status",
            headers = commonHeaders(cseq) + extraHeaders,
            body = body,
        )
    }

    private fun sendMessage(
        startLine: String,
        headers: List<Pair<String, String>>,
        body: ByteArray,
    ) {
        val wire = ByteArrayOutputStream()
        wire.write(startLine.toByteArray(Charsets.US_ASCII))
        wire.write(CRLF_BYTES)
        headers.forEach { (name, value) ->
            wire.write("$name: $value".toByteArray(Charsets.US_ASCII))
            wire.write(CRLF_BYTES)
        }
        if (body.isNotEmpty()) {
            wire.write("Content-Length: ${body.size}".toByteArray(Charsets.US_ASCII))
            wire.write(CRLF_BYTES)
        }
        wire.write(CRLF_BYTES)
        wire.write(body)
        synchronized(writeLock) {
            val currentOutput = output ?: throw IOException("ICCOA RTSP socket is not connected")
            currentOutput.write(wire.toByteArray())
            currentOutput.flush()
        }
    }

    private fun commonHeaders(cseq: Int?): List<Pair<String, String>> = buildList {
        add("Date" to requireNotNull(DATE_FORMAT.get()).format(Date()))
        add("User-Agent" to USER_AGENT)
        if (cseq != null) add("CSeq" to cseq.toString())
    }

    private fun streamUri(): String = "rtsp://$host/wfd1.0/streamid=0"

    private fun reportStopped(error: Throwable?) {
        if (!stoppedReported.compareAndSet(false, true)) return
        running.set(false)
        state = State.STOPPED
        onStopped(error)
    }

    private fun updateStage(next: WiredIccoaRtspStage) {
        onStageChanged(next)
    }

    private fun resolveHost(value: String): InetAddress =
        if (value == LOOPBACK_HOST) InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        else InetAddress.getByName(value)

    companion object {
        private const val RTSP_VERSION = "RTSP/1.0"
        private const val RTSP_OK = 200
        private const val CRLF = "\r\n"
        private val CRLF_BYTES = CRLF.toByteArray(Charsets.US_ASCII)
        private const val USER_AGENT = "stagefright/1.0"
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val CONNECT_ATTEMPTS = 20
        private const val CONNECT_TIMEOUT_MILLIS = 100
        private const val CONNECT_RETRY_MILLIS = 100L
        private const val SOCKET_BUFFER_SIZE = 327_680
        private const val DEFAULT_UIBC_PORT = 4321
        private const val UIBC_CAPABILITY = "wfd_uibc_capability"
        private const val UIBC_ENCRYPTED = "uibc_encrypted=true"
        private const val TRIGGER_METHOD = "wfd_trigger_method"
        private const val VIDEO_FORMAT_SPEC =
            "28 00 01 01 ffffffff ffffffff ffffffff 00 0000 0000 00 none none"
        private val PORT_PATTERN = Regex("""(?:^|;)\s*port=(\d+)(?:;|$)""")
        private val DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
        }

        internal fun parameterValue(body: String, name: String): String? =
            body.lineSequence()
                .map { it.trimEnd('\r') }
                .firstOrNull { it.substringBefore(':').trim().equals(name, ignoreCase = true) }
                ?.substringAfter(':', "")
                ?.trim()
    }
}

internal class WiredIccoaUibcClient(
    private val host: String,
    private val onConnected: () -> Unit,
    private val onFailure: (Throwable) -> Unit = {},
) : Closeable {
    private val running = AtomicBoolean(false)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "android-link-uibc").apply { isDaemon = true }
    }
    private val writeLock = Any()
    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null

    fun start(port: Int) {
        if (!running.compareAndSet(false, true)) return
        worker.execute {
            try {
                val connected = connectWithRetry(port)
                if (!running.get()) {
                    connected.close()
                    return@execute
                }
                socket = connected
                output = connected.getOutputStream()
                onConnected()
            } catch (error: Throwable) {
                if (running.get()) onFailure(error)
                running.set(false)
            }
        }
    }

    fun send(payload: ByteArray): Boolean = synchronized(writeLock) {
        val current = output ?: return false
        try {
            current.write(payload)
            current.flush()
            true
        } catch (_: IOException) {
            false
        }
    }

    override fun close() {
        running.set(false)
        output = null
        runCatching { socket?.close() }
        socket = null
        worker.shutdownNow()
    }

    private fun connectWithRetry(port: Int): Socket {
        var lastFailure: IOException? = null
        repeat(CONNECT_ATTEMPTS) {
            if (!running.get()) throw IOException("ICCOA UIBC session was closed")
            val candidate = Socket()
            try {
                candidate.connect(
                    InetSocketAddress(resolveHost(host), port),
                    CONNECT_TIMEOUT_MILLIS,
                )
                candidate.tcpNoDelay = true
                return candidate
            } catch (error: IOException) {
                runCatching { candidate.close() }
                lastFailure = error
                Thread.sleep(CONNECT_RETRY_MILLIS)
            }
        }
        throw IOException("Could not connect ICCOA UIBC channel $host:$port", lastFailure)
    }

    private fun resolveHost(value: String): InetAddress =
        if (value == LOOPBACK_HOST) InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        else InetAddress.getByName(value)

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val CONNECT_ATTEMPTS = 20
        private const val CONNECT_TIMEOUT_MILLIS = 100
        private const val CONNECT_RETRY_MILLIS = 100L
    }
}
