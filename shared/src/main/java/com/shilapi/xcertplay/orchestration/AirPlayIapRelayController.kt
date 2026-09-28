package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Owns the transport-only iAP2 session accepted from an AirPlay type-130 stream.
 *
 * This layer negotiates and drains the iAP2 link, but deliberately sends no Identification, MFi,
 * Wi-Fi, or CarPlay control messages. A later E01 wireless controller can replace the monitor with
 * [com.shilapi.xcertplay.transport.Iap2WirelessControlClient] once its endpoint data is available.
 */
internal class AirPlayIapRelayController(
    private val onDebug: (String) -> Unit,
    private val openSession: (BlockingDuplexByteStream) -> RelaySession = { stream ->
        Iap2RelaySession(
            Iap2Session.openTunnel(
                stream,
                traceContext = "airplay-relay",
                onTrace = onDebug,
            ),
        )
    },
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "airplay-iap-relay").apply { isDaemon = true }
    },
) : Closeable {
    internal interface RelaySession : Closeable {
        val isClosed: Boolean
        fun awaitReady(timeoutMillis: Long): Boolean
        fun receiveMessageId(timeoutMillis: Long): Int?
    }

    private val lock = Any()
    private var closed = false
    private var activeSession: RelaySession? = null

    fun accept(stream: BlockingDuplexByteStream): Boolean {
        val initialRejection = synchronized(lock) {
            when {
                closed -> "AirPlay iAP relay rejected: controller is closed"
                activeSession != null -> "AirPlay iAP relay rejected: another tunnel is active"
                else -> null
            }
        }
        if (initialRejection != null) {
            emit(initialRejection)
            return false
        }

        val session = try {
            openSession(stream)
        } catch (error: Throwable) {
            if (error is Error) throw error
            emit(
                "AirPlay iAP relay could not open: " +
                    "${error.message ?: error.javaClass.simpleName}",
            )
            return false
        }
        val accepted = synchronized(lock) {
            if (closed || activeSession != null) {
                false
            } else {
                activeSession = session
                true
            }
        }
        if (!accepted) {
            closeBestEffort(session)
            return false
        }

        return try {
            executor.execute { monitor(session) }
            emit("AirPlay iAP relay tunnel accepted")
            true
        } catch (error: Throwable) {
            synchronized(lock) {
                if (activeSession === session) activeSession = null
            }
            closeBestEffort(session)
            if (error is Error) throw error
            emit(
                "AirPlay iAP relay worker rejected: " +
                    "${error.message ?: error.javaClass.simpleName}",
            )
            false
        }
    }

    override fun close() {
        val session = synchronized(lock) {
            if (closed) return
            closed = true
            activeSession.also { activeSession = null }
        }
        executor.shutdownNow()
        closeBestEffort(session)
        try {
            executor.awaitTermination(CLOSE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        emit("AirPlay iAP relay controller closed")
    }

    private fun monitor(session: RelaySession) {
        try {
            if (!session.awaitReady(READY_TIMEOUT_MILLIS)) {
                if (isCurrent(session)) emit("AirPlay iAP relay link readiness timed out")
                return
            }
            if (!isCurrent(session)) return
            emit("AirPlay iAP relay link ready; transport-only monitor active")
            var firstMessageLogged = false
            while (isCurrent(session) && !session.isClosed) {
                val messageId = session.receiveMessageId(RECEIVE_POLL_MILLIS) ?: continue
                if (!firstMessageLogged) {
                    firstMessageLogged = true
                    emit("AirPlay iAP relay received first message=0x${messageId.toString(16)}")
                }
            }
        } catch (error: Throwable) {
            if (error is Error) throw error
            if (isCurrent(session)) {
                emit(
                    "AirPlay iAP relay ended: " +
                        "${error.message ?: error.javaClass.simpleName}",
                )
            }
        } finally {
            synchronized(lock) {
                if (activeSession === session) activeSession = null
            }
            closeBestEffort(session)
        }
    }

    private fun isCurrent(session: RelaySession): Boolean = synchronized(lock) {
        !closed && activeSession === session
    }

    private fun closeBestEffort(session: Closeable?) {
        try {
            session?.close()
        } catch (error: Throwable) {
            emit(
                "AirPlay iAP relay close failed: " +
                    "${error.message ?: error.javaClass.simpleName}",
            )
        }
    }

    private fun emit(message: String) {
        try {
            onDebug(message)
        } catch (_: Exception) {
            // Diagnostics must not change relay behavior.
        }
    }

    private class Iap2RelaySession(
        private val session: Iap2Session,
    ) : RelaySession {
        override val isClosed: Boolean get() = session.isClosed

        override fun awaitReady(timeoutMillis: Long): Boolean =
            session.awaitReady(timeoutMillis)

        override fun receiveMessageId(timeoutMillis: Long): Int? =
            session.recv(timeoutMillis)?.messageId

        override fun close() = session.close()
    }

    private companion object {
        const val READY_TIMEOUT_MILLIS = 30_000L
        const val RECEIVE_POLL_MILLIS = 1_000L
        const val CLOSE_TIMEOUT_MILLIS = 1_000L
    }
}
