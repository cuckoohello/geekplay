package com.shilapi.xcertplay.androidlink

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class AndroidLinkHeadUnitConfig(
    val carId: ByteArray,
    val display: AndroidLinkDisplayConfig,
    val microphoneSupported: Boolean,
    val voiceWakeSupported: Boolean = true,
    val customData: ByteArray = byteArrayOf(0, 0),
    val sdkVersion: String = "GeekPlay ICCOA 1.2",
)

internal class AndroidLinkProtocolChannels(
    private val sessionKey: ByteArray,
    private val certificate: AndroidLinkCertificate,
    private val config: AndroidLinkHeadUnitConfig,
    private val onCertificateSent: () -> Unit,
    private val onControlReady: () -> Unit,
    private val onFailure: (AndroidLinkFailureKind, Throwable) -> Unit,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val workers: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "android-link-channel").apply { isDaemon = true }
    }
    private val sockets = mutableSetOf<Socket>()
    private val socketLock = Any()
    @Volatile private var controlSocket: Socket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        workers.execute(::runCertificateChannel)
        workers.execute(::runControlChannel)
        workers.execute { drainEncryptedChannel(AoaSocketMultiplexer.MEDIA_PORT) }
        workers.execute { drainEncryptedChannel(AoaSocketMultiplexer.SENSOR_PORT) }
    }

    fun sendForeground(): Boolean {
        val socket = controlSocket ?: return false
        return runCatching {
            synchronized(socket) {
                UCarProtocolCodec.write(
                    socket.getOutputStream(),
                    UCarMessage(
                        sequenceId = UCarProtocolCodec.nextSequenceId(),
                        sourceIsPhone = false,
                        dataFormat = UCarDataFormat.PROTOBUF,
                        messageType = UCarMessageType.SEND,
                        category = UCarCategory.CONTROL,
                        method = METHOD_NOTIFY_FOREGROUND,
                        body = ProtoWire.encode {
                            int64(1, System.currentTimeMillis())
                        },
                    ),
                    sessionKey,
                )
            }
        }.isSuccess
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        synchronized(socketLock) {
            sockets.toList().forEach { runCatching { it.close() } }
            sockets.clear()
        }
        controlSocket = null
        sessionKey.fill(0)
        workers.shutdownNow()
    }

    private fun runCertificateChannel() {
        var socket: Socket? = null
        try {
            val connected = connectLoopback(AoaSocketMultiplexer.CERT_PORT)
            socket = connected
            connected.use {
                UCarProtocolCodec.write(
                    it.getOutputStream(),
                    UCarMessage(
                        sequenceId = UCarProtocolCodec.nextSequenceId(),
                        sourceIsPhone = false,
                        dataFormat = UCarDataFormat.PROTOBUF,
                        messageType = UCarMessageType.SEND,
                        category = UCarCategory.CERTIFICATE,
                        method = METHOD_CERTIFICATE,
                        body = ProtoWire.encode {
                            bytes(1, certificate.encoded.toByteArray(Charsets.UTF_8))
                        },
                    ),
                    sessionKey,
                )
                onCertificateSent()
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(AndroidLinkFailureKind.CERTIFICATE_REJECTED, error)
        } finally {
            socket?.let(::forgetSocket)
        }
    }

    private fun runControlChannel() {
        try {
            val socket = connectLoopback(AoaSocketMultiplexer.CONTROL_PORT)
            controlSocket = socket
            onControlReady()
            workers.execute { heartbeatLoop(socket) }
            val input = socket.getInputStream()
            while (running.get()) {
                val message = UCarProtocolCodec.read(input, sessionKey)
                when {
                    message.category == UCarCategory.CONTROL &&
                        message.method == METHOD_GET_CONFIG_REQUEST -> sendConfigResponse(socket, message)
                    message.messageType == UCarMessageType.SEND_SYNC -> sendAck(socket, message)
                }
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(AndroidLinkFailureKind.INTERNAL, error)
        } finally {
            controlSocket?.let(::forgetSocket)
            controlSocket = null
        }
    }

    private fun heartbeatLoop(socket: Socket) {
        try {
            while (running.get() && !socket.isClosed) {
                synchronized(socket) {
                    UCarProtocolCodec.write(
                        socket.getOutputStream(),
                        UCarMessage(
                            sequenceId = UCarProtocolCodec.nextSequenceId(),
                            sourceIsPhone = false,
                            dataFormat = UCarDataFormat.PROTOBUF,
                            messageType = UCarMessageType.SEND,
                            category = UCarCategory.CONTROL,
                            method = METHOD_HEARTBEAT,
                            body = ProtoWire.encode {
                                int64(1, System.currentTimeMillis())
                            },
                        ),
                        sessionKey,
                    )
                }
                Thread.sleep(HEARTBEAT_INTERVAL_MILLIS)
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(AndroidLinkFailureKind.INTERNAL, error)
        }
    }

    private fun sendConfigResponse(socket: Socket, request: UCarMessage) {
        val display = config.display
        val body = ProtoWire.encode {
            bytes(1, config.carId)
            int32(2, display.width)
            int32(3, display.height)
            int32(4, display.densityDpi)
            int32(5, display.width)
            int32(6, display.height)
            int32(7, display.fps)
            bool(8, false)
            bool(9, false)
            bool(10, false)
            int32(11, 36)
            bool(12, false)
            bool(13, config.microphoneSupported)
            bool(14, false)
            bool(15, config.voiceWakeSupported)
            bytes(16, config.customData)
            string(17, config.sdkVersion)
        }
        synchronized(socket) {
            UCarProtocolCodec.write(
                socket.getOutputStream(),
                UCarMessage(
                    sequenceId = request.sequenceId,
                    sourceIsPhone = false,
                    dataFormat = UCarDataFormat.PROTOBUF,
                    messageType = UCarMessageType.RESPONSE,
                    category = UCarCategory.CONTROL,
                    method = METHOD_GET_CONFIG_RESPONSE,
                    body = body,
                ),
                sessionKey,
            )
        }
    }

    private fun sendAck(socket: Socket, request: UCarMessage) {
        synchronized(socket) {
            UCarProtocolCodec.write(
                socket.getOutputStream(),
                UCarMessage(
                    sequenceId = request.sequenceId,
                    sourceIsPhone = false,
                    dataFormat = UCarDataFormat.RAW,
                    messageType = UCarMessageType.RESPONSE,
                    category = UCarCategory.ACK,
                    method = 0,
                ),
                sessionKey,
            )
        }
    }

    private fun drainEncryptedChannel(port: Int) {
        try {
            val socket = connectLoopback(port)
            val input = socket.getInputStream()
            while (running.get()) {
                UCarProtocolCodec.read(input, sessionKey)
            }
        } catch (error: Throwable) {
            if (running.get()) onFailure(AndroidLinkFailureKind.INTERNAL, error)
        }
    }

    private fun connectLoopback(port: Int): Socket {
        var lastFailure: IOException? = null
        repeat(CONNECT_ATTEMPTS) {
            if (!running.get()) throw IOException("ICCOA channels were closed")
            val socket = Socket()
            try {
                socket.keepAlive = true
                socket.tcpNoDelay = true
                socket.connect(
                    InetSocketAddress(
                        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
                        port,
                    ),
                    CONNECT_TIMEOUT_MILLIS,
                )
                synchronized(socketLock) { sockets += socket }
                return socket
            } catch (error: IOException) {
                runCatching { socket.close() }
                lastFailure = error
                Thread.sleep(CONNECT_RETRY_MILLIS)
            }
        }
        throw IOException("Timed out opening ICCOA channel on port $port", lastFailure)
    }

    private fun forgetSocket(socket: Socket) {
        synchronized(socketLock) { sockets -= socket }
    }

    companion object {
        private const val METHOD_HEARTBEAT = 1
        private const val METHOD_NOTIFY_FOREGROUND = 4
        private const val METHOD_GET_CONFIG_REQUEST = 24
        private const val METHOD_GET_CONFIG_RESPONSE = 25
        private const val METHOD_CERTIFICATE = 1
        private const val CONNECT_ATTEMPTS = 100
        private const val CONNECT_TIMEOUT_MILLIS = 100
        private const val CONNECT_RETRY_MILLIS = 100L
        private const val HEARTBEAT_INTERVAL_MILLIS = 2_000L
    }
}
