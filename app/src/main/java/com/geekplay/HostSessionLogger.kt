package com.geekplay

import android.content.Context
import android.os.Handler
import android.os.Process
import com.geekplay.ui.host.HostUiShell
import java.io.Closeable
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

internal class HostSessionLogger(
    context: Context,
    private val mainHandler: Handler,
    private val shell: () -> HostUiShell?,
    private val visible: () -> Boolean,
    private val fileName: String,
) : Closeable {
    private val logLines = ScreenLogBuffer(MAX_SCREEN_LOG_LINES)
    private val pendingScreenLogs = ArrayDeque<PendingLog>()
    private val pendingScreenLogsLock = Any()
    private var screenDrainPosted = false
    private var logRenderScheduled = false
    private var sessionLog: SessionLogFile? = null
    private val baseDirectory = context.getExternalFilesDir(null) ?: context.filesDir
    private val logFile = File(File(baseDirectory, "logs"), fileName)

    val file: File get() = logFile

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
        logRenderScheduled = false
        refreshLogView(System.currentTimeMillis())
    }

    fun initialize() {
        val activeLog = SessionLogFile(logFile)
        runCatching {
            activeLog.reset(
                "geekplay log started " +
                    "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} " +
                    "pid=${Process.myPid()} path=${logFile.absolutePath}",
            )
        }
        sessionLog = activeLog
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

    fun renderedText(): String = logLines.renderedText()

    fun clearScreen() {
        synchronized(pendingScreenLogsLock) {
            pendingScreenLogs.clear()
            screenDrainPosted = false
        }
        mainHandler.removeCallbacks(drainScreenLogs)
        logLines.clear()
        mainHandler.removeCallbacks(expireOldLogLines)
        mainHandler.removeCallbacks(renderLogLines)
        logRenderScheduled = false
        shell()?.setLogText("")
    }

    fun scrollToBottom() = shell()?.scrollLogsToBottom()

    override fun close() {
        clearScreen()
        sessionLog?.close()
        sessionLog = null
    }

    private fun appendScreenLog(timestampMillis: Long, message: String) {
        logLines.add(timestampMillis, formattedLogLine(message, timestampMillis))
        if (!logRenderScheduled) {
            logRenderScheduled = true
            mainHandler.postDelayed(renderLogLines, LOG_RENDER_INTERVAL_MILLIS)
        }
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
        logLines.expireBefore(cutoff)
        shell()?.setLogText(logLines.renderedText())
        scrollToBottom()

        mainHandler.removeCallbacks(expireOldLogLines)
        logLines.firstTimestampMillis?.let { oldest ->
            val delay = (oldest + LOG_RETENTION_MILLIS - nowMillis + 1L).coerceAtLeast(1L)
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
