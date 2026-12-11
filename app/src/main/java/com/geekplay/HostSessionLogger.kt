package com.geekplay

import android.content.Context
import android.os.Handler
import android.util.Log
import android.widget.Toast
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.ui.host.HostUiShell
import java.io.Closeable
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

internal class HostSessionLogger(
    private val context: Context,
    private val mainHandler: Handler,
    private val shell: () -> HostUiShell?,
    private val visible: () -> Boolean,
    protocol: SessionLogProtocol,
) : Closeable {
    private val logLines = ScreenLogBuffer(MAX_SCREEN_LOG_LINES)
    private val screenLogLock = Any()
    private val pendingScreenLogs = ArrayDeque<PendingLog>()
    private val pendingScreenLogsLock = Any()
    private var screenDrainPosted = false
    private var logRenderScheduled = false
    private var sessionLog: SessionLogFile? = null
    private val logFile = File(sessionLogDirectory(context), protocol.fileName)

    private val drainScreenLogs = Runnable {
        val pending = synchronized(pendingScreenLogsLock) {
            screenDrainPosted = false
            pendingScreenLogs.toList().also { pendingScreenLogs.clear() }
        }
        if (visible()) {
            pending.forEach { entry -> appendScreenLog(entry.timestampMillis, entry.message) }
        }
    }
    private val expireOldLogLines = Runnable { refreshLogView(System.currentTimeMillis()) }
    private val renderLogLines = Runnable {
        synchronized(screenLogLock) { logRenderScheduled = false }
        refreshLogView(System.currentTimeMillis())
    }

    fun initialize() {
        sessionLog = SessionLogFile(logFile, onWriteFailure = { error ->
            Log.w("GeekPlaySessionLog", "Session log recording stopped", error)
            mainHandler.post {
                Toast.makeText(context.applicationContext, com.geekplay.ui.host.R.string.host_check_log_write_failed,
                    Toast.LENGTH_LONG).show()
            }
        })
    }

    fun beginConnection(method: ConnectionMethodKey, kind: ConnectionMethodKind, networkMode: WirelessHotspotMode?) {
        val message = buildString {
            append("protocol=${method.protocol.value} method=${method.method.value}")
            append(" transport=${if (kind == ConnectionMethodKind.USB) "wired" else "wireless"}")
            networkMode?.let { append(" wifiMode=${it.name}") }
        }
        sessionLog?.appendTimestamped(message, System.currentTimeMillis(), beginsConnection = true)
    }

    fun append(message: String) {
        val now = System.currentTimeMillis()
        appendFileLog(message, now)
        if (visible()) appendScreenLog(now, message)
    }

    fun appendProtocol(
        generation: Long,
        expectedGeneration: () -> Long,
        message: String,
    ) = appendBatched(
        message = message,
        generation = generation,
        expectedGeneration = expectedGeneration,
    )

    fun renderedText(): String = synchronized(screenLogLock) { logLines.renderedText() }

    fun clearScreen() {
        synchronized(pendingScreenLogsLock) {
            pendingScreenLogs.clear()
            screenDrainPosted = false
        }
        mainHandler.removeCallbacks(drainScreenLogs)
        synchronized(screenLogLock) {
            logLines.clear()
            logRenderScheduled = false
        }
        mainHandler.removeCallbacks(expireOldLogLines)
        mainHandler.removeCallbacks(renderLogLines)
        shell()?.setLogText("")
    }

    fun scrollToBottom() = shell()?.scrollLogsToBottom()

    override fun close() {
        clearScreen()
        sessionLog?.close()
        sessionLog = null
    }

    private fun appendScreenLog(timestampMillis: Long, message: String) {
        var scheduleRender = false
        synchronized(screenLogLock) {
            logLines.add(timestampMillis, formattedLogLine(message, timestampMillis))
            if (!logRenderScheduled) {
                logRenderScheduled = true
                scheduleRender = true
            }
        }
        if (scheduleRender) mainHandler.postDelayed(renderLogLines, LOG_RENDER_INTERVAL_MILLIS)
    }

    private fun appendFileLog(message: String, timestampMillis: Long) =
        sessionLog?.appendTimestamped(message, timestampMillis)

    private fun appendBatched(
        message: String,
        generation: Long,
        expectedGeneration: () -> Long,
    ) {
        val now = System.currentTimeMillis()
        appendFileLog(message, now)
        if (!visible()) return
        synchronized(pendingScreenLogsLock) {
            pendingScreenLogs.addLast(PendingLog(generation, now, message))
            if (pendingScreenLogs.size > MAX_SCREEN_LOG_LINES) pendingScreenLogs.removeFirst()
            if (!screenDrainPosted) {
                screenDrainPosted = true
                mainHandler.post {
                    val pending = synchronized(pendingScreenLogsLock) {
                        screenDrainPosted = false
                        pendingScreenLogs.toList().also { pendingScreenLogs.clear() }
                    }
                    if (visible()) {
                        pending.filter { it.generation == expectedGeneration() }
                            .forEach { appendScreenLog(it.timestampMillis, it.message) }
                    }
                }
            }
        }
    }

    private fun formattedLogLine(message: String, nowMillis: Long): String =
        "${SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(nowMillis))}  $message"

    private fun refreshLogView(nowMillis: Long) {
        if (!visible()) return
        val cutoff = nowMillis - LOG_RETENTION_MILLIS
        val (text, oldest) = synchronized(screenLogLock) {
            logLines.expireBefore(cutoff)
            logLines.renderedText() to logLines.firstTimestampMillis
        }
        shell()?.setLogText(text)
        scrollToBottom()

        mainHandler.removeCallbacks(expireOldLogLines)
        oldest?.let { firstTimestampMillis ->
            val delay = (firstTimestampMillis + LOG_RETENTION_MILLIS - nowMillis + 1L)
                .coerceAtLeast(1L)
            mainHandler.postDelayed(expireOldLogLines, delay)
        }
    }

    private companion object {
        private data class PendingLog(
            val generation: Long,
            val timestampMillis: Long,
            val message: String,
        )

        const val LOG_RETENTION_MILLIS = 5 * 60_000L
        const val LOG_RENDER_INTERVAL_MILLIS = 100L
        const val MAX_SCREEN_LOG_LINES = 100
    }
}

internal enum class SessionLogProtocol(val fileName: String, val displayName: String) {
    CARPLAY("carplay.log", "CarPlay"),
    CARLIFE("carlife.log", "CarLife"),
}

internal fun sessionLogDirectory(context: Context): File =
    File(context.getExternalFilesDir(null) ?: context.filesDir, "logs")
