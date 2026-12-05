package com.geekplay

import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.ArrayDeque
import java.util.Locale

private const val MAX_LOG_BYTES = 64 * 1024
private const val OMITTED = "[Only the end of this session is included.]\n"
private val reportTimestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSxx", Locale.ROOT)

internal data class DiagnosticReportLog(val text: String, val shortened: Boolean)

/** Select a single identifiable connection from the already sanitized export. */
internal fun latestDiagnosticReportLog(export: File): DiagnosticReportLog? = export.bufferedReader().use { reader ->
    val header = reader.readLine() ?: return@use null
    var newest: ReportLogTail? = null
    var current: ReportLogTail? = null
    var sectionHasStart = false
    var newestUnscoped: Instant? = null
    reader.forEachLine { line ->
        if (line.startsWith("=== ") && line.endsWith(" ===")) {
            current = null
            sectionHasStart = false
            return@forEachLine
        }
        val message = sessionLogMessage(line) ?: return@forEachLine
        if (message.startsWith(SessionLogFile.CONNECTION_START)) {
            current = null
            val start = logInstant(line) ?: return@forEachLine
            sectionHasStart = true
            if (newest?.start?.let { it > start } != true) {
                current = ReportLogTail(start, header, line)
                newest = current
            }
        } else if (!sectionHasStart) {
            val time = logInstant(line) ?: return@forEachLine
            if (newestUnscoped?.let { it >= time } != true) newestUnscoped = time
        } else {
            current?.append(line)
        }
    }
    // Do not substitute an older session when the latest records have no reliable boundary.
    newest?.takeUnless { tail -> newestUnscoped?.let { it > tail.start } == true }?.snapshot()
}

private fun logInstant(line: String): Instant? = try {
    OffsetDateTime.parse(line.substringBefore("  "), reportTimestamp).toInstant()
} catch (_: DateTimeParseException) {
    null
}

private class ReportLogTail(val start: Instant, header: String, firstLine: String) {
    private val prefix = "$header\n$firstLine\n"
    private val budget = MAX_LOG_BYTES - prefix.toByteArray(Charsets.UTF_8).size - OMITTED.length
    private val lines = ArrayDeque<Pair<String, Int>>()
    private var used = 0
    private var shortened = false

    fun append(line: String) {
        val bytes = line.toByteArray(Charsets.UTF_8).size + 1
        lines.addLast(line to bytes)
        used += bytes
        while (used > budget) {
            used -= lines.removeFirst().second
            shortened = true
        }
    }

    fun snapshot() = DiagnosticReportLog(buildString {
        append(prefix)
        if (shortened) append(OMITTED)
        lines.forEach { appendLine(it.first) }
    }, shortened)
}
