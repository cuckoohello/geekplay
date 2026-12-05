package com.geekplay

import java.io.File
import java.io.IOException
import java.io.Writer

internal data class SessionLogEnvironment(val appVersion: String, val profile: String?, val androidApi: Int)
internal const val SESSION_LOG_FILENAME = "geekplay-session.log"

internal class SessionLogExport(private val logDirectory: File, private val cacheDirectory: File) {
    /** One prepared file is shared by all the delivery methods for this request. */
    fun prepare(environment: SessionLogEnvironment): File? = synchronized(cacheLock) {
        cacheDirectory.mkdirs()
        pruneCache()
        val target = File.createTempFile("geekplay-session-", ".log", cacheDirectory)
        val hasLogs = try {
            target.bufferedWriter().use { writer ->
                writer.appendLine("GeekPlay session log | version=${environment.appVersion} profile=${environment.profile ?: "unknown"} androidApi=${environment.androidApi}")
                writer.appendLine("Contains locally retained connection records. Sensitive fields are masked.")
                var any = false
                for (protocol in SessionLogProtocol.entries) {
                    if (writeProtocol(writer, protocol)) any = true
                }
                any
            }
        } catch (failure: Exception) {
            target.delete()
            throw failure
        }
        if (target.length() > MAX_EXPORT_BYTES) {
            target.delete()
            throw IOException("Session log export exceeded its size limit")
        }
        if (hasLogs) target else {
            target.delete()
            null
        }
    }

    private fun pruneCache() {
        val now = System.currentTimeMillis()
        val files = cacheDirectory.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        var retained = 0
        for (file in files) {
            if (file.extension == "log" && now - file.lastModified() <= CACHE_RETENTION_MS &&
                retained < MAX_CACHED_EXPORTS - 1 && file.length() <= MAX_EXPORT_BYTES
            ) {
                retained++
            } else if (!file.delete()) {
                throw IOException("Could not make space for the session log export")
            }
        }
    }

    private fun writeProtocol(writer: Writer, protocol: SessionLogProtocol): Boolean {
        val segments = SessionLogFile.openSegments(File(logDirectory, protocol.fileName))
        var started = false
        var leadingContinuation = false
        try {
            for (segment in segments) {
                val records = RetainedLogReader(segment)
                while (true) {
                    val line = records.nextLine() ?: break
                    if (line == SessionLogFile.SEGMENT_CONTINUED) {
                        if (!started) leadingContinuation = true
                        continue
                    }
                    val message = sessionLogMessage(line) ?: continue
                    val connectionStart = message.startsWith(SessionLogFile.CONNECTION_START)
                    val legacyConnection = isLegacySessionLogRecord(line, message)
                    if (!started && !leadingContinuation && !connectionStart && !legacyConnection) continue
                    if (!started) {
                        writer.appendLine().appendLine("=== ${protocol.displayName} ===")
                        if (leadingContinuation && !connectionStart) writer.appendLine("[Earlier connection records have rotated out.]")
                        else if (legacyConnection) writer.appendLine("[Older records do not include complete connection boundaries.]")
                        started = true
                    }
                    writer.appendLine(sanitizeSessionLogLine(line))
                }
            }
        } finally {
            segments.forEach { runCatching { it.close() } }
        }
        return started
    }

    private companion object {
        const val MAX_CACHED_EXPORTS = 2
        const val CACHE_RETENTION_MS = 24 * 60 * 60_000L
        // At most four bounded segments, plus the report and section headers.
        const val MAX_EXPORT_BYTES = 4 * SessionLogFile.SEGMENT_BYTES + 64 * 1024
        val cacheLock = Any()
    }
}

private val sensitiveLogTail = Regex(
    """(?i)\b(?:(?:wifi[ _-]?)?pass(?:word|wd|phrase|code)|psk|ssid|passwordHash|pin|(?:pairing|access)[ _-]?code|credentials?|""" +
        """(?:api|access|private|shared|session|encryption|signing)[ _-]?key|(?:access|refresh|auth)?[ _-]?token|secret|authorization|""" +
        """udid|serial(?:[ _-]?number)?|(?:client|controller|device|phone|accessory|session|pairing)[ _-]?id|""" +
        """(?:phone|device|peer|user|bluetooth|network|host|service)?[ _-]?name|location|latitude|longitude|coordinates|""" +
        """payload|challenge|proof|certificate|fingerprint|nonce|signature|wifiMac|bssid|hostMac|macAddress|(?:file)?path)["']?\s*[:=]""",
)
private val privateLogTokens = listOf(
    Regex("""(?i)\b[a-z][a-z0-9+.-]*://[^\s,;]+"""),
    Regex("""(?i)(?<![0-9a-f])(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}(?![0-9a-f])"""),
    Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b"""),
    Regex("""(?i)(?<![\w:])(?:[0-9a-f]{0,4}:){2,8}[0-9a-f:.]*(?:%[a-z0-9_.-]+)?(?![\w:])"""),
    Regex("""(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"""),
    Regex("""(?i)\b(?:0x)?[0-9a-f]{12,}\b"""),
    Regex("""\b[A-Za-z0-9+/_=-]{32,}\b"""),
    Regex("""[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}"""),
    Regex("""(?<!\S)/(?:[^\s/,]+/)+[^\s,;]+"""),
)

internal fun sanitizeSessionLogLine(line: String): String {
    val message = sessionLogMessage(line)
    val time = if (message == null) null else line.substringBefore("  ")
    var body = message ?: line
    if ("-----BEGIN" in body || "-----END" in body) return "*"
    // Values such as an SSID or passphrase can contain spaces and even other key=value tokens.
    sensitiveLogTail.find(body)?.takeIf { it.range.last + 1 < body.length }
        ?.let { body = body.substring(0, it.range.last + 1) + "*" }
    for (pattern in privateLogTokens) body = body.replace(pattern, "*")
    return (if (time == null) body else "$time  $body").filter { it >= ' ' || it == '\t' }
}
