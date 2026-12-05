package com.geekplay

import java.io.BufferedOutputStream
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class SessionLogFile(
    private val file: File,
    private val segmentBytes: Long = SEGMENT_BYTES,
    private val onWriteFailure: (IOException) -> Unit = {},
) : Closeable {
    private val lock = Any()
    private val writerExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(MAX_PENDING_LINES),
        { task -> Thread(task, "geekplay-log-writer").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )
    private var output: BufferedOutputStream? = null
    private var bytesWritten = 0L
    private var hasConnection = false
    private var writeFailed = false
    private var closed = false
    private val lineFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    init { require(segmentBytes >= 128) }

    fun appendTimestamped(message: String, timestampMillis: Long, beginsConnection: Boolean = false) = enqueue {
        val prefix = if (beginsConnection) CONNECTION_START else ""
        val singleLine = message.replace('\r', ' ').replace('\n', ' ')
        writeLine("${lineFormatter.format(Date(timestampMillis))}  $prefix$singleLine", beginsConnection)
    }

    private fun enqueue(write: () -> Unit) {
        synchronized(lock) {
            if (closed) return
            writerExecutor.execute {
                if (writeFailed) return@execute
                try {
                    synchronized(fileLock) { write() }
                } catch (error: IOException) {
                    writeFailed = true
                    closeOutput()
                    onWriteFailure(error)
                }
            }
        }
    }

    private fun writeLine(line: String, beginsConnection: Boolean) {
        if (output == null) openOutput()
        var bytes = line.toByteArray(StandardCharsets.UTF_8)
        val maxLine = minOf(MAX_LINE_BYTES.toLong(), segmentBytes - CONTINUED_BYTES.size - 1).toInt()
        if (bytes.size > maxLine) {
            var end = maxLine - 3
            while (end > 0 && bytes[end].toInt() and 0xc0 == 0x80) end--
            bytes = bytes.copyOf(end) + "...".toByteArray()
        }
        if (bytesWritten + bytes.size + 1 > segmentBytes) {
            output?.close()
            output = null
            if (!file.renameTo(previousSegment(file))) throw IOException("Could not rotate the session log")
            output = FileOutputStream(file, true).buffered()
            bytesWritten = 0L
            if (hasConnection && !beginsConnection) {
                output?.write(CONTINUED_BYTES)
                bytesWritten = CONTINUED_BYTES.size.toLong()
            }
        }
        val activeOutput = checkNotNull(output)
        activeOutput.write(bytes)
        activeOutput.write('\n'.code)
        activeOutput.flush()
        bytesWritten += bytes.size + 1
        hasConnection = hasConnection || beginsConnection
    }

    private fun openOutput() {
        file.parentFile?.mkdirs()
        trimOldSegment(file)
        val previous = previousSegment(file)
        trimOldSegment(previous)
        hasConnection = containsConnection(file) || containsConnection(previous)
        bytesWritten = file.length()
        output = FileOutputStream(file, true).buffered()
        if (bytesWritten == 0L && hasConnection) {
            output?.write(CONTINUED_BYTES)
            bytesWritten = CONTINUED_BYTES.size.toLong()
        }
    }

    private fun trimOldSegment(segment: File) {
        if (!segment.isFile || segment.length() <= segmentBytes) return
        val staging = File(segment.parentFile, "${segment.name}.trim")
        try {
            FileInputStream(segment).buffered().use { input ->
                val offset = segment.length() - segmentBytes + CONTINUED_BYTES.size
                if (input.skip(offset) != offset) throw IOException("Could not seek the retained log tail")
                while (true) {
                    val byte = input.read()
                    if (byte == -1 || byte == '\n'.code) break
                }
                staging.outputStream().buffered().use { target ->
                    target.write(CONTINUED_BYTES)
                    input.copyTo(target)
                }
            }
            if (!staging.renameTo(segment)) throw IOException("Could not retain the existing log tail")
        } finally {
            if (staging.exists()) staging.delete()
        }
    }

    private fun closeOutput() {
        runCatching { output?.close() }
        output = null
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            writerExecutor.shutdown()
        }
        writerExecutor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        synchronized(fileLock) { closeOutput() }
    }

    companion object {
        const val SEGMENT_BYTES = 5L * 1024 * 1024
        const val MAX_LINE_BYTES = 16 * 1024
        const val CONNECTION_START = "CONNECTION START "
        const val SEGMENT_CONTINUED = "[session log continued]"
        private val CONTINUED_BYTES = "$SEGMENT_CONTINUED\n".toByteArray()
        const val MAX_PENDING_LINES = 1024
        private val fileLock = Any()

        private fun previousSegment(file: File) = File(file.parentFile, "${file.nameWithoutExtension}.prev.log")

        private fun containsConnection(file: File): Boolean = file.isFile && file.inputStream().use { source ->
            val records = RetainedLogReader(source)
            generateSequence(records::nextLine).any { line ->
                line == SEGMENT_CONTINUED || sessionLogMessage(line)?.let { message ->
                    message.startsWith(CONNECTION_START) || isLegacySessionLogRecord(line, message)
                } == true
            }
        }

        /** Opening the descriptors under the rotation lock keeps the snapshot stable across renames. */
        fun openSegments(file: File): List<InputStream> = synchronized(fileLock) {
            val streams = mutableListOf<InputStream>()
            try {
                for (segment in listOf(previousSegment(file), file)) {
                    if (!segment.isFile) continue
                    val stream = FileInputStream(segment)
                    streams += stream
                    val length = segment.length()
                    if (length > SEGMENT_BYTES) stream.channel.position(length - SEGMENT_BYTES)
                    streams[streams.lastIndex] = boundedLogInput(stream, minOf(length, SEGMENT_BYTES))
                }
                streams
            } catch (error: IOException) {
                streams.forEach { runCatching { it.close() } }
                throw error
            }
        }
    }
}

internal class RetainedLogReader(source: InputStream) {
    private val input = BufferedInputStream(source)
    private val buffer = ByteArray(SessionLogFile.MAX_LINE_BYTES)

    fun nextLine(): String? {
        var length = 0
        var oversize = false
        while (true) {
            when (val byte = input.read()) {
                -1 -> if (length == 0 && !oversize) return null else break
                '\n'.code -> break
                else -> if (length < buffer.size) buffer[length++] = byte.toByte() else oversize = true
            }
        }
        if (oversize) return ""
        return String(buffer, 0, length, Charsets.UTF_8).replace('\uFFFD', '?')
    }
}

private val logTimestamp = Regex("""(?:\d{4}-\d{2}-\d{2}T)?\d{2}:\d{2}:\d{2}\.\d{3}(?:[+-]\d{4})?""")
internal fun sessionLogMessage(line: String): String? = line.substringAfter("  ", "")
    .takeIf { it.isNotBlank() && line.substringBefore("  ").matches(logTimestamp) }

internal fun isLegacySessionLogRecord(line: String, message: String): Boolean =
    line.substringBefore("  ").length == 12 && (
        message.startsWith("Starting CarPlay at ") || message.startsWith("CarLife failure CL-") ||
            message.endsWith(" transport attached")
        )

private fun boundedLogInput(source: InputStream, size: Long): InputStream = object : InputStream() {
    private var remaining = size

    override fun read(): Int {
        if (remaining == 0L) return -1
        return source.read().also { if (it >= 0) remaining-- }
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return -1
        return source.read(bytes, offset, minOf(remaining, length.toLong()).toInt()).also {
            if (it > 0) remaining -= it
        }
    }

    override fun close() = source.close()
}
