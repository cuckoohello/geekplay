package com.geekplay.airplay

import android.util.Log
import com.geekplay.mfi.MfiAuthenticator
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

data class AirPlayDeviceInfo(
    val name: String,
    val deviceId: String,
    val wifiMac: String,
    val model: String,
)

/** Session lifecycle and command callbacks for the driver/UI layer. */
interface AirPlaySessionListener {
    fun onSessionActive(session: AirPlaySession) {}
    fun onSessionEnded(session: AirPlaySession) {}
    fun onTransportError(message: String) {}
    fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {}
    fun onHostUiRequested(session: AirPlaySession) {}
    fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {}
    fun onDebugLog(message: String) {}
}

/** Stream transport seam; media decode/render is supplied by a later layer. */
interface AirPlayMediaHandler {
    fun onScreen(session: AirPlaySession, type: Int, stream: Map<String, Any?>): Int? = null
    fun onAudio(session: AirPlaySession, type: Int, stream: Map<String, Any?>): Map<String, Any?>? = null
    fun onDataStream(session: AirPlaySession, stream: Map<String, Any?>): Map<String, Any?>? = null
    fun onFeedback(session: AirPlaySession): Map<String, Any?>? = null
    fun onAudioDuck(session: AirPlaySession, ducked: Boolean, params: Map<String, Any?>) {}
    fun onTeardown(session: AirPlaySession, type: Int) {}
    fun onSessionClosed(session: AirPlaySession) {}
    fun setIapTunnelHandler(handler: ((BlockingDuplexByteStream) -> Boolean)?) {}
    fun onSetupResponseSent(session: AirPlaySession) {}
}

/**
 * One CarPlay AirPlay control connection.
 *
 * It owns the RTSP framing, pairing/auth/info routing, the encrypted event channel used for HID
 * input, stream SETUP/TEARDOWN routing, the NTP timing exchange, and the keep-alive socket.
 */
class AirPlaySession(
    private val socket: Socket,
    private val config: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    private val mfi: MfiAuthenticator?,
    private val listener: AirPlaySessionListener,
    private val media: AirPlayMediaHandler,
) : Closeable {
    internal val pairSetup = PairSetup(identity, pairings)
    internal val pairVerify = PairVerify(identity, pairings)
    internal var cipher: ControlCipher? = null
    internal var deviceBtMac = ""
    internal val activeStreams = linkedSetOf<Int>()

    private val closed = AtomicBoolean(false)
    private val notified = AtomicBoolean(false)
    private var eventServer: ServerSocket? = null
    private var eventSocket: Socket? = null
    private var eventCipher: ControlCipher? = null
    private var eventCseq = 0
    private var pendingNightMode: Boolean? = null
    private var pendingViewArea: Int? = null
    private val firstTouchSendLogged = AtomicBoolean(false)
    private val touchSendFailureLogged = AtomicBoolean(false)
    private val ntp = NtpClock()
    private var keepAliveSocket: DatagramSocket? = null
    private var keepAliveThread: Thread? = null
    private val eventWriteLock = Any()
    private val eventThreads = CopyOnWriteArrayList<Thread>()
    private val peerLiveness = AirPlayPeerLiveness()

    val host: String = socket.inetAddress?.hostAddress ?: ""
    val localAddress: InetAddress? = socket.localAddress
    internal val isWireless: Boolean = config.wirelessAudio
    private val peerAddress: InetAddress? = socket.inetAddress
    internal val remoteAddress: InetAddress?
        get() = (socket.remoteSocketAddress as? InetSocketAddress)?.address
    val controllerId: String? get() = pairVerify.verifiedControllerId
    val sharedSecret: ByteArray? get() = pairVerify.shared?.copyOf()

    fun syncedNtp(): BigInteger = ntp.syncedNtp()

    internal fun logDebug(message: String) = debugLog(message)

    internal fun logTrace(message: String) {
        if (config.diagnosticLoggingEnabled) trace(message)
    }

    fun start() {
        Thread(::runControl, "airplay-control").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeClose(socket)
        try {
            media.onSessionClosed(this)
        } catch (error: Exception) {
            Log.w(TAG, "airplay media stream teardown failed", error)
        }
        teardown()
        if (notified.compareAndSet(false, true)) listener.onSessionEnded(this)
    }

    internal fun closeForDisplayChange() {
        notified.set(true)
        close()
    }

    fun sendCommand(command: Map<String, Any?>): Boolean = synchronized(eventWriteLock) {
        sendCommandLocked(command)
    }

    private fun sendCommandLocked(command: Map<String, Any?>): Boolean {
        val socket = eventSocket ?: return false
        val cipher = eventCipher ?: return false
        eventCseq++
        val body = BplistCodec.encode(command)
        val head = "POST /command RTSP/1.0\r\n" +
            "Content-Type: $PLIST_CONTENT_TYPE\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "CSeq: $eventCseq\r\n\r\n"
        if (
            config.diagnosticLoggingEnabled &&
            shouldTraceAirPlayEventCommand(command["type"] as? String)
        ) {
            trace("airplay event tx headers=$head bodyHex=${body.toTraceHex()}")
        }
        return try {
            val bytes = cipher.encrypt(head.toByteArray(Charsets.US_ASCII) + body)
            val output = socket.getOutputStream()
            output.write(bytes)
            output.flush()
            true
        } catch (error: Exception) {
            Log.w(TAG, "airplay event command failed type=${command["type"]}", error)
            close()
            false
        }
    }

    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        val scaled = contacts.map {
            it.copy(x = it.x * config.main.widthPixels, y = it.y * config.main.heightPixels)
        }
        val report = AirPlayHid.touchReport(scaled)
        val sent = sendHidReport(AirPlayHid.TOUCH_HID_UID, report)
        if (sent && firstTouchSendLogged.compareAndSet(false, true)) {
            val first = scaled.firstOrNull()
            Log.i(
                TAG,
                "airplay touch report sent contacts=${scaled.size} first=" +
                    "(${first?.x},${first?.y},down=${first?.down}) report=${report.toHexString()}",
            )
        } else if (!sent && touchSendFailureLogged.compareAndSet(false, true)) {
            Log.w(TAG, "airplay touch dropped: event channel is not ready")
        }
        return sent
    }

    fun sendKnob(state: AirPlayKnobState, momentary: Boolean = true): Boolean {
        if (!sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(state))) return false
        return !momentary ||
            sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(AirPlayKnobState()))
    }

    fun sendKnobSelect(down: Boolean) =
        sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(AirPlayKnobState(select = down)))

    fun sendMedia(index: Int): Boolean =
        sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(index)) &&
            sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(0))

    fun sendTelephony(index: Int) {
        sendHidReport(AirPlayHid.TELEPHONY_HID_UID, AirPlayHid.telephonyReport(index))
        sendHidReport(AirPlayHid.TELEPHONY_HID_UID, AirPlayHid.telephonyReport(0))
    }

    fun isEventChannelReady(): Boolean = synchronized(eventWriteLock) {
        !closed.get() && eventSocket != null && eventCipher != null
    }

    fun invokeSiri(): Boolean = synchronized(eventWriteLock) {
        if (!sendCommandLocked(siriCommand(2))) return@synchronized false
        try {
            Thread.sleep(SIRI_ACTION_INTERVAL_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        sendCommandLocked(siriCommand(3))
    }

    private fun siriCommand(action: Int): Map<String, Any?> =
        linkedMapOf("type" to "requestSiri", "params" to linkedMapOf("siriAction" to action))

    fun sendIapMessage(data: ByteArray, timeoutMillis: Long = 0L): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        val command = linkedMapOf<String, Any?>(
            "type" to "iAPSendMessage",
            "params" to linkedMapOf("data" to data),
        )
        if (timeoutMillis == 0L) return sendCommand(command)

        val deadlineNanos = System.nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND
        while (true) {
            val sent = synchronized(eventWriteLock) {
                if (eventSocket == null || eventCipher == null) {
                    null
                } else {
                    sendCommandLocked(command)
                }
            }
            if (sent != null) return sent
            if (closed.get()) return false

            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) return false
            val sleepMillis = minOf(
                EVENT_READY_POLL_MILLIS,
                (remainingNanos + NANOS_PER_MILLISECOND - 1) / NANOS_PER_MILLISECOND,
            ).coerceAtLeast(1)
            try {
                Thread.sleep(sleepMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    fun setNightMode(night: Boolean): Boolean = synchronized(eventWriteLock) {
        pendingNightMode = night
        sendPendingNightModeLocked()
    }

    fun showViewArea(index: Int): Boolean = synchronized(eventWriteLock) {
        val areaCount = config.main.viewAreas?.size ?: 1
        if (index !in 0 until areaCount) return@synchronized false
        pendingViewArea = index
        sendPendingViewAreaLocked()
        true
    }

    private fun sendPendingNightModeLocked(): Boolean {
        val night = pendingNightMode ?: return true
        val sent = sendCommandLocked(
            linkedMapOf("type" to "setNightMode", "params" to linkedMapOf("nightMode" to night)),
        )
        if (sent) pendingNightMode = null
        return sent
    }

    private fun sendPendingViewAreaLocked(): Boolean {
        val index = pendingViewArea ?: return true
        val areaCount = config.main.viewAreas?.size ?: 1
        val sent = sendCommandLocked(AirPlayInfoPlist.viewAreaCommand(index, areaCount))
        if (sent) pendingViewArea = null
        return sent
    }

    private fun sendHidReport(uid: Int, report: ByteArray): Boolean =
        sendCommand(
            linkedMapOf(
                "type" to "hidSendReport",
                "uuid" to uid.toString(16),
                "hidReport" to report,
            ),
        )

    private fun runControl() {
        val accumulated = ByteAccumulator(
            initialCapacity = READ_CHUNK_BYTES,
            maximumCapacity = MAX_RTSP_ACCUMULATED_BYTES,
        )
        val buffer = ByteArray(READ_CHUNK_BYTES)
        var closeReason = "session closed"
        try {
            socket.soTimeout = CONTROL_READ_POLL_MILLIS
            socket.keepAlive = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            while (!closed.get()) {
                val count = try {
                    input.read(buffer)
                } catch (_: SocketTimeoutException) {
                    if (peerLiveness.isExpired()) {
                        closeReason = "peer activity timeout"
                        break
                    }
                    // A read poll is not a framing boundary. Keep both partial RTSP messages
                    // and encrypted records (including cipher nonce state) for the next read.
                    continue
                }
                if (count < 0) {
                    closeReason = "peer EOF"
                    break
                }
                if (count == 0) continue
                peerLiveness.onActivity()
                var plaintext: ByteArray
                val activeCipher = cipher
                if (activeCipher != null) {
                    plaintext = try {
                        activeCipher.decryptChunk(buffer, 0, count)
                    } catch (error: Exception) {
                        closeReason = "control decrypt failed: ${error.message ?: error.javaClass.simpleName}"
                        Log.e(
                            TAG,
                            "airplay $closeReason encrypted=${activeCipher.pendingEncryptedBytes}",
                            error,
                        )
                        break
                    }
                } else {
                    plaintext = buffer.copyOf(count)
                }
                accumulated.append(plaintext, 0, plaintext.size)
                val parsed = RtspMessage.parseMessages(
                    accumulated.bytes,
                    accumulated.offset,
                    accumulated.size,
                )
                accumulated.consume(parsed.consumedBytes)
                for (request in parsed.messages) {
                    val cseq = request.headers["cseq"] ?: "-"
                    val path = request.path.lowercase()
                    val logControlExchange =
                        config.diagnosticLoggingEnabled ||
                            (
                                !path.endsWith("/feedback") &&
                                    !(request.method == "POST" && path.endsWith("/command"))
                            )
                    if (logControlExchange) {
                        debugLog(
                            "airplay rx ${request.method} ${request.path} " +
                                "cseq=$cseq body=${request.body.size}",
                        )
                    }
                    if (config.diagnosticLoggingEnabled) {
                        trace(
                            "airplay control rx headers=${request.headers} " +
                                "bodyHex=${request.body.toTraceHex()}",
                        )
                    }
                    val response = try {
                        handle(request)
                    } catch (error: Exception) {
                        Log.e(
                            TAG,
                            "airplay handler failed ${request.method} ${request.path} cseq=$cseq",
                            error,
                        )
                        RtspMessage.Response(status = 500)
                    }
                    if (logControlExchange) {
                        debugLog(
                            "airplay tx status=${response.status ?: 200} " +
                                "cseq=$cseq body=${response.body.size}",
                        )
                    }
                    val wire = RtspMessage.buildResponse(request, response)
                    if (config.diagnosticLoggingEnabled) {
                        trace("airplay control tx wireHex=${wire.toTraceHex()}")
                    }
                    output.write(cipher?.encrypt(wire) ?: wire)
                    if (cipher == null && pairVerify.controlKeys != null) {
                        val keys = pairVerify.controlKeys!!
                        cipher = ControlCipher(keys.readKey, keys.writeKey)
                        debugLog("airplay control encryption enabled")
                    }
                }
                output.flush()
                notifySetupResponseSent()
            }
        } catch (error: RtspProtocolException) {
            closeReason = "control RTSP protocol violation: ${error.message}"
            if (!closed.get()) Log.e(TAG, "airplay $closeReason", error)
        } catch (error: Exception) {
            closeReason = "control I/O failed: ${error.message ?: error.javaClass.simpleName}"
            if (!closed.get()) Log.e(TAG, "airplay $closeReason", error)
        } finally {
            debugLog("airplay control closing reason=$closeReason activeStreams=$activeStreams")
            close()
        }
    }

    private fun handle(request: RtspMessage.Request): RtspMessage.Response {
        when (request.method) {
            "SETUP" -> return handleSetup(request)
            "RECORD" -> {
                listener.onSessionActive(this)
                return RtspMessage.Response(status = 200)
            }
            "TEARDOWN" -> return handleTeardown(request)
        }

        val path = request.path.lowercase()
        return when {
            path.endsWith("/pair-setup") -> RtspMessage.Response(
                headers = mapOf("Content-Type" to PAIRING_CONTENT_TYPE),
                body = pairSetup.handle(request.body),
            )
            path.endsWith("/pair-verify") -> RtspMessage.Response(
                headers = mapOf("Content-Type" to PAIRING_CONTENT_TYPE),
                body = pairVerify.handle(request.body),
            )
            path.endsWith("/auth-setup") -> {
                val body = mfi?.let { MfiSapAuthSetup.handle(request.body, it) }
                if (body == null) RtspMessage.Response(status = 400)
                else RtspMessage.Response(headers = mapOf("Content-Type" to OCTET_CONTENT_TYPE), body = body)
            }
            path.endsWith("/info") -> {
                val info = AirPlayInfoPlist.build(config)
                if (request.body.isNotEmpty()) {
                    val requestInfo = try {
                        BplistCodec.decode(request.body).toString()
                    } catch (_: Exception) {
                        "<unparseable ${request.body.size} bytes>"
                    }
                    debugLog("airplay /info request=$requestInfo")
                }
                Log.i(
                    TAG,
                    "airplay /info features=${info["features"]} " +
                        "audioFormats=${(info["audioFormats"] as? List<*>)?.size ?: 0} " +
                        "audioLatencies=${(info["audioLatencies"] as? List<*>)?.size ?: 0}",
                )
                debugLog(
                    "airplay /info audio=${if (config.wirelessAudio) "wireless PCM+Opus" else "wired PCM"} " +
                        "microphone=${config.microphone}",
                )
                debugLog("airplay /info displays=${info["displays"]}")
                RtspMessage.Response(
                    headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
                    body = BplistCodec.encode(info),
                )
            }
            request.method == "POST" && path.endsWith("/command") -> handleCommand(request)
            request.method == "POST" && path.endsWith("/feedback") -> {
                peerLiveness.onFeedback()
                val body = media.onFeedback(this)
                if (body == null) {
                    RtspMessage.Response(status = 200)
                } else {
                    RtspMessage.Response(
                        headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
                        body = BplistCodec.encode(body),
                    )
                }
            }
            else -> RtspMessage.Response(status = 200)
        }
    }

    private fun notifySetupResponseSent() {
        try {
            media.onSetupResponseSent(this)
        } catch (error: Exception) {
            Log.w(TAG, "airplay SETUP response callback failed", error)
        }
    }

    private fun debugLog(message: String) {
        Log.i(TAG, message)
        try {
            listener.onDebugLog(message)
        } catch (error: Exception) {
            Log.w(TAG, "debug log callback failed", error)
        }
    }

    private fun trace(message: String) {
        try {
            listener.onDebugLog("TRACE $message")
        } catch (error: Exception) {
            Log.w(TAG, "trace log callback failed", error)
        }
    }

    private fun handleSetup(request: RtspMessage.Request): RtspMessage.Response {
        val dict = try {
            asMap(BplistCodec.decode(request.body)) ?: return RtspMessage.Response(status = 400)
        } catch (error: Exception) {
            Log.e(TAG, "airplay SETUP plist decode failed body=${request.body.size}", error)
            return RtspMessage.Response(status = 400)
        }
        debugLog("airplay SETUP keys=${dict.keys.sorted()}")
        val streams = dict["streams"] as? List<*>
        if (streams != null) {
            val responseStreams = handleStreams(streams)
            debugLog("airplay SETUP response streams=$responseStreams")
            val body = BplistCodec.encode(linkedMapOf("streams" to responseStreams))
            if (config.diagnosticLoggingEnabled) {
                trace("airplay SETUP response bplistHex=${body.toTraceHex()}")
            }
            return RtspMessage.Response(headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE), body = body)
        }

        val name = string(dict["name"])
        val deviceId = string(dict["deviceID"])
        val wifiMac = string(dict["macAddress"]).lowercase()
        val model = string(dict["model"])
        if (deviceId.isNotEmpty()) deviceBtMac = deviceId
        if (name.isNotEmpty() || deviceId.isNotEmpty() || wifiMac.isNotEmpty()) {
            listener.onDeviceInfo(this, AirPlayDeviceInfo(name, deviceId, wifiMac, model))
        }

        val peerTimingPort = long(dict["timingPort"])?.toInt() ?: 0
        val response = linkedMapOf<String, Any?>(
            "timingPort" to openTiming(peerTimingPort),
            "eventPort" to openEvent(),
        )
        if (dict["keepAliveLowPower"] == true || dict["keepAliveLowPower"] == 1L) {
            response["keepAlivePort"] = openKeepAlive()
        }
        val features = mutableListOf<String>()
        if (config.hevc) features.add("hevc")
        features.add("iAPChannel")
        features.add("viewAreas")
        if (config.cluster != null) features.add("altScreen")
        response["enabledFeatures"] = features
        return RtspMessage.Response(
            headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
            body = BplistCodec.encode(response),
        )
    }

    private fun handleStreams(streams: List<*>): List<Any?> {
        val result = arrayListOf<Any?>()
        for (entry in streams) {
            val stream = asMap(entry) ?: continue
            val type = long(stream["type"])?.toInt() ?: continue
            debugLog("airplay SETUP stream type=$type payload=$stream")
            when (type) {
                STREAM_TYPE_MAIN_SCREEN, STREAM_TYPE_ALT_SCREEN -> {
                    val port = media.onScreen(this, type, stream)
                    debugLog("airplay screen stream type=$type dataPort=${port ?: "rejected"}")
                    if (port != null) {
                        activeStreams.add(type)
                        result.add(linkedMapOf("type" to type, "dataPort" to port))
                    }
                }
                STREAM_TYPE_MAIN_AUDIO, STREAM_TYPE_ALT_AUDIO, STREAM_TYPE_MAIN_HIGH_AUDIO -> {
                    val streamResponse = media.onAudio(this, type, stream)
                    debugLog(
                        "airplay audio stream type=$type accepted=${streamResponse != null} " +
                            "dataPort=${streamResponse?.get("dataPort") ?: "none"} " +
                            "controlPort=${streamResponse?.get("controlPort") ?: "none"}",
                    )
                    if (streamResponse != null) {
                        activeStreams.add(type)
                        result.add(streamResponse)
                    }
                }
                STREAM_TYPE_DATA -> {
                    val streamResponse = media.onDataStream(this, stream)
                    debugLog(
                        "airplay data stream type=$type accepted=${streamResponse != null} " +
                            "dataPort=${streamResponse?.get("dataPort") ?: "none"}",
                    )
                    if (streamResponse != null) {
                        activeStreams.add(type)
                        result.add(streamResponse)
                    }
                }
                else -> debugLog("airplay unsupported stream type=$type")
            }
        }
        peerLiveness.setStreaming(activeStreams.isNotEmpty())
        return result
    }

    private fun handleCommand(request: RtspMessage.Request): RtspMessage.Response {
        val body = try {
            asMap(BplistCodec.decode(request.body)) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap<String, Any?>()
        }
        val type = string(body["type"])
        val params = asMap(body["params"]) ?: emptyMap()
        debugLog("airplay command type=$type keys=${params.keys.sorted()}")
        when (type) {
            "duckAudio" -> media.onAudioDuck(this, true, params)
            "unduckAudio" -> media.onAudioDuck(this, false, params)
        }
        if (type == "modesChanged") {
            val resources = (params["resources"] as? List<*>)
                ?.mapNotNull(::asMap)
                ?.sortedBy { long(it["resourceID"]) ?: Long.MAX_VALUE }
                ?.joinToString { resource ->
                    "id=${long(resource["resourceID"])} owner=${long(resource["entity"])} " +
                        "permanent=${long(resource["permanentEntity"])}"
                }
            debugLog("airplay modesChanged resources=${resources ?: "missing"}")
        }
        if (type == "requestUI") listener.onHostUiRequested(this)
        listener.onCommand(this, type, params)
        return RtspMessage.Response(status = 200)
    }

    private fun handleTeardown(request: RtspMessage.Request): RtspMessage.Response {
        var decodedBody: Any? = null
        val types = try {
            val decoded = BplistCodec.decode(request.body)
            decodedBody = decoded
            val dict = asMap(decoded)
            (dict?.get("streams") as? List<*>)
                ?.mapNotNull { entry -> long(asMap(entry)?.get("type"))?.toInt() }
                ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }

        debugLog(
            "airplay TEARDOWN types=$types activeBefore=$activeStreams " +
                "body=${request.body.size} bytes payload=$decodedBody",
        )
        if (config.diagnosticLoggingEnabled) {
            trace("airplay TEARDOWN raw${request.body.size}Hex=${request.body.toTraceHex()}")
        }

        if (types.isEmpty()) {
            activeStreams.toList().forEach { media.onTeardown(this, it) }
            activeStreams.clear()
        } else {
            types.forEach { type -> if (activeStreams.remove(type)) media.onTeardown(this, type) }
        }
        peerLiveness.setStreaming(activeStreams.isNotEmpty())
        return RtspMessage.Response(status = 200)
    }

    private fun openTiming(peerPort: Int): Int {
        val port = ntp.listen()
        if (peerPort > 0) peerAddress?.let { ntp.start(it, peerPort) }
        return port
    }

    private fun openKeepAlive(): Int {
        val socket = DatagramSocket(null)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
        keepAliveSocket = socket
        keepAliveThread = Thread({ runKeepAlive(socket) }, "airplay-keepalive").apply {
            isDaemon = true
            start()
        }
        return socket.localPort
    }

    private fun runKeepAlive(socket: DatagramSocket) {
        val buffer = ByteArray(512)
        while (!closed.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                if (packet.address == peerAddress && packet.length > 0) {
                    peerLiveness.onActivity()
                }
            } catch (_: Exception) {
                if (closed.get()) return
            }
        }
    }

    private fun openEvent(): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("::"))
        eventServer = server
        spawnEvent("airplay-event-accept") { acceptEvent(server) }
        return server.localPort
    }

    private fun teardown() {
        ntp.close()
        safeClose(keepAliveSocket)
        keepAliveSocket = null
        keepAliveThread?.interrupt()
        keepAliveThread = null
        safeClose(eventServer)
        eventServer = null
        safeClose(eventSocket)
        eventSocket = null
        eventCipher = null
        eventThreads.forEach { it.interrupt() }
        eventThreads.clear()
    }

    private fun acceptEvent(server: ServerSocket) {
        try {
            val socket = server.accept()
            socket.setSoLinger(true, 0)
            // Interactive HID writes must not wait for an earlier packet's delayed TCP ACK.
            socket.tcpNoDelay = true
            debugLog(
                "airplay event connection accepted from ${socket.remoteSocketAddress} " +
                    "noDelay=${socket.tcpNoDelay}",
            )
            eventSocket = socket
            val shared = pairVerify.shared
            if (shared == null) {
                Log.e(TAG, "airplay event rejected: pair-verify shared secret unavailable")
                safeClose(socket)
                close()
                return
            }
            val writeKey = AirPlayCrypto.hkdfSha512(
                shared,
                "Events-Salt".asciiBytes(),
                "Events-Write-Encryption-Key".asciiBytes(),
                32,
            )
            val readKey = AirPlayCrypto.hkdfSha512(
                shared,
                "Events-Salt".asciiBytes(),
                "Events-Read-Encryption-Key".asciiBytes(),
                32,
            )
            eventCipher = ControlCipher(readKey, writeKey)
            synchronized(eventWriteLock) {
                sendPendingNightModeLocked()
                sendPendingViewAreaLocked()
            }
            runEventRead(socket)
        } catch (error: Exception) {
            if (!closed.get()) {
                Log.e(TAG, "airplay event accept failed", error)
                close()
            }
        }
    }

    private fun runEventRead(socket: Socket) {
        var closeReason = "event connection closed"
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val plaintext = ByteAccumulator(
                initialCapacity = READ_CHUNK_BYTES,
                maximumCapacity = MAX_RTSP_ACCUMULATED_BYTES,
            )
            val buffer = ByteArray(READ_CHUNK_BYTES)
            while (!closed.get()) {
                val count = input.read(buffer)
                if (count < 0) break
                val cipher = eventCipher ?: break
                val decrypted = try {
                    cipher.decryptChunk(buffer, 0, count)
                } catch (error: Exception) {
                    Log.e(
                        TAG,
                        "airplay event decrypt failed encrypted=${cipher.pendingEncryptedBytes}",
                        error,
                    )
                    break
                }
                plaintext.append(decrypted, 0, decrypted.size)
                val parsed = RtspMessage.parseMessages(
                    plaintext.bytes,
                    plaintext.offset,
                    plaintext.size,
                )
                plaintext.consume(parsed.consumedBytes)
                for (message in parsed.messages) {
                    if (message.method.startsWith("RTSP/") || message.method.startsWith("HTTP/")) continue
                    debugLog(
                        "airplay event rx ${message.method} ${message.path} cseq=${message.headers["cseq"] ?: "-"} body=${message.body.size}",
                    )
                    val response = RtspMessage.buildResponse(message, RtspMessage.Response(status = 200))
                    if (config.diagnosticLoggingEnabled) {
                        trace(
                            "airplay event rx headers=${message.headers} " +
                                "bodyHex=${message.body.toTraceHex()}",
                        )
                        trace("airplay event tx wireHex=${response.toTraceHex()}")
                    }
                    synchronized(eventWriteLock) {
                        output.write(cipher.encrypt(response))
                        output.flush()
                    }
                }
            }
        } catch (error: RtspProtocolException) {
            closeReason = "event RTSP protocol violation: ${error.message}"
            if (!closed.get()) Log.e(TAG, "airplay $closeReason", error)
        } catch (error: Exception) {
            closeReason = "event read failed: ${error.message ?: error.javaClass.simpleName}"
            if (!closed.get()) Log.e(TAG, "airplay $closeReason", error)
        } finally {
            debugLog("airplay event connection closed reason=$closeReason")
            if (eventSocket === socket) eventSocket = null
            eventCipher = null
            safeClose(socket)
            if (!closed.get()) close()
        }
    }

    private fun spawnEvent(name: String, body: () -> Unit) {
        val thread = Thread(body, name).apply { isDaemon = true }
        eventThreads.add(thread)
        thread.start()
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val PLIST_CONTENT_TYPE = "application/x-apple-binary-plist"
        const val PAIRING_CONTENT_TYPE = "application/pairing+tlv8"
        const val OCTET_CONTENT_TYPE = "application/octet-stream"

        const val STREAM_TYPE_MAIN_SCREEN = 110
        const val STREAM_TYPE_ALT_SCREEN = 111
        const val STREAM_TYPE_MAIN_AUDIO = 100
        const val STREAM_TYPE_ALT_AUDIO = 101
        const val STREAM_TYPE_MAIN_HIGH_AUDIO = 102
        const val STREAM_TYPE_DATA = 130

        const val READ_CHUNK_BYTES = 16 * 1024
        const val MAX_RTSP_ACCUMULATED_BYTES =
            RtspMessage.MAX_HEADER_BYTES + RtspMessage.MAX_BODY_BYTES + READ_CHUNK_BYTES + 4
        const val CONTROL_READ_POLL_MILLIS = 1_000
        const val EVENT_READY_POLL_MILLIS = 25L
        const val NANOS_PER_MILLISECOND = 1_000_000L
        const val SIRI_ACTION_INTERVAL_MILLIS = 5L
    }
}

/**
 * Control/low-power activity, independent of video frame rate or audio playback.
 * Five observed feedback intervals tolerate temporary loss; the longer initial/idle
 * deadline covers pairing and senders that have not established a feedback cadence.
 */
internal class AirPlayPeerLiveness(
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var lastActivityNanos = nanoTime()
    private var lastFeedbackNanos: Long? = null
    private var feedbackIntervalNanos = 2_000_000_000L
    private var streaming = false

    @Synchronized
    fun onActivity() {
        lastActivityNanos = nanoTime()
    }

    @Synchronized
    fun onFeedback() {
        val now = nanoTime()
        lastFeedbackNanos?.let { previous ->
            feedbackIntervalNanos = maxOf(
                feedbackIntervalNanos,
                (now - previous).coerceIn(0, IDLE_TIMEOUT_NANOS / MISSED_FEEDBACKS),
            )
        }
        lastFeedbackNanos = now
        lastActivityNanos = now
    }

    @Synchronized
    fun setStreaming(active: Boolean) {
        if (streaming == active) return
        streaming = active
        lastActivityNanos = nanoTime()
        if (!active) {
            lastFeedbackNanos = null
            feedbackIntervalNanos = 2_000_000_000L
        }
    }

    @Synchronized
    fun isExpired(): Boolean {
        val timeout = if (streaming && lastFeedbackNanos != null) {
            (feedbackIntervalNanos * MISSED_FEEDBACKS)
                .coerceIn(ACTIVE_TIMEOUT_NANOS, IDLE_TIMEOUT_NANOS)
        } else {
            IDLE_TIMEOUT_NANOS
        }
        return nanoTime() - lastActivityNanos >= timeout
    }

    private companion object {
        const val MISSED_FEEDBACKS = 5
        const val ACTIVE_TIMEOUT_NANOS = 10_000_000_000L
        const val IDLE_TIMEOUT_NANOS = 60_000_000_000L
    }
}

internal fun safeClose(closeable: Closeable?) {
    try {
        closeable?.close()
    } catch (_: Exception) {
        // Best-effort close.
    }
}

internal fun shouldTraceAirPlayEventCommand(type: String?): Boolean =
    type != "hidSendReport"

internal fun ByteArray.toTraceHex(maxBytes: Int = 256): String {
    require(maxBytes >= 0) { "maxBytes must not be negative" }
    val shown = minOf(size, maxBytes)
    return buildString(shown * 2 + 24) {
        for (index in 0 until shown) {
            val value = this@toTraceHex[index].toInt() and 0xff
            append(HEX_DIGITS[value ushr 4])
            append(HEX_DIGITS[value and 0x0f])
        }
        if (shown < size) append("...(+${size - shown}B)")
    }
}

private const val HEX_DIGITS = "0123456789abcdef"

private fun asMap(value: Any?): Map<String, Any?>? {
    val map = value as? Map<*, *> ?: return null
    val result = LinkedHashMap<String, Any?>(map.size)
    for ((key, entry) in map) result[key.toString()] = entry
    return result
}

private fun string(value: Any?): String = value as? String ?: ""

private fun long(value: Any?): Long? = (value as? Number)?.toLong()
