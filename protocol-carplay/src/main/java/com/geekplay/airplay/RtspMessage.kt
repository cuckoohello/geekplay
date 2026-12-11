package com.geekplay.airplay

/**
 * RTSP/HTTP-style request framing for the CarPlay control channel.
 *
 * The control connection on TCP :7000 speaks a text request line plus headers plus an optional
 * body, using the same framing RTSP and HTTP share. Encryption, once pair-verify completes, wraps
 * this framing in a separate layer.
 */
object RtspMessage {
    data class Request(
        val method: String,
        val path: String,
        val protocol: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    data class Response(
        val protocol: String? = null,
        val status: Int? = null,
        val statusText: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    data class Parsed(val messages: List<Request>, val rest: ByteArray)
    internal data class WindowParsed(
        val messages: List<Request>,
        val consumedBytes: Int,
    )

    internal const val MAX_HEADER_BYTES = 16 * 1024
    internal const val MAX_BODY_BYTES = 1024 * 1024

    private val headerEnd = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
    private val statusText = mapOf(
        200 to "OK",
        400 to "Bad Request",
        404 to "Not Found",
        500 to "Internal Server Error",
    )

    /** Parses as many complete messages as are buffered, retaining any partial remainder. */
    fun parseMessages(buffer: ByteArray): Parsed {
        val parsed = parseMessages(buffer, 0, buffer.size)
        return Parsed(
            messages = parsed.messages,
            rest = buffer.copyOfRange(parsed.consumedBytes, buffer.size),
        )
    }

    /** Parses a bounded accumulator window without copying its unconsumed suffix. */
    internal fun parseMessages(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): WindowParsed {
        require(offset >= 0 && length >= 0 && offset <= buffer.size - length)
        val messages = ArrayList<Request>()
        val windowEnd = offset + length
        var cursor = offset
        while (cursor < windowEnd) {
            val headerEndIndex = indexOf(buffer, headerEnd, cursor, windowEnd)
            if (headerEndIndex == null) {
                if (windowEnd - cursor > MAX_HEADER_BYTES) {
                    throw RtspProtocolException(
                        "RTSP header exceeds $MAX_HEADER_BYTES bytes without terminator",
                    )
                }
                break
            }
            val headerLength = headerEndIndex - cursor
            if (headerLength > MAX_HEADER_BYTES) {
                throw RtspProtocolException("RTSP header exceeds $MAX_HEADER_BYTES bytes")
            }
            val headerText = String(buffer, cursor, headerLength, Charsets.US_ASCII)
            val lines = headerText.split("\r\n")
            if (lines.isEmpty()) {
                cursor = headerEndIndex + headerEnd.size
                continue
            }
            val requestLine = lines.first().split(" ", limit = 3)
            val headers = HashMap<String, String>()
            var contentLength: Int? = null
            for (line in lines.drop(1)) {
                val separator = line.indexOf(':')
                if (separator == -1) continue
                val name = line.substring(0, separator).trim().lowercase()
                val value = line.substring(separator + 1).trim()
                if (name == "content-length") {
                    val declared = parseContentLength(value)
                    if (contentLength != null && contentLength != declared) {
                        throw RtspProtocolException("Conflicting Content-Length headers")
                    }
                    contentLength = declared
                }
                headers[name] = value
            }
            val bodyStart = headerEndIndex + headerEnd.size
            val bodyLength = contentLength ?: 0
            if (bodyLength > windowEnd - bodyStart) break
            val bodyEnd = bodyStart + bodyLength
            messages.add(
                Request(
                    method = requestLine[0],
                    path = requestLine.getOrElse(1) { "" },
                    protocol = requestLine.getOrElse(2) { "RTSP/1.0" },
                    headers = headers,
                    body = buffer.copyOfRange(bodyStart, bodyEnd),
                ),
            )
            cursor = bodyEnd
        }
        return WindowParsed(messages, cursor - offset)
    }

    private fun parseContentLength(value: String): Int {
        if (value.isEmpty()) {
            throw RtspProtocolException("Content-Length is empty")
        }
        if (value[0] == '-') {
            throw RtspProtocolException("Content-Length is negative")
        }
        if (value.any { it !in '0'..'9' }) {
            throw RtspProtocolException("Content-Length is not a decimal integer")
        }
        val length = value.toLongOrNull()
            ?: throw RtspProtocolException("Content-Length overflows")
        if (length > MAX_BODY_BYTES) {
            throw RtspProtocolException("Content-Length exceeds $MAX_BODY_BYTES bytes")
        }
        return length.toInt()
    }

    /** Builds a response, echoing the request protocol and CSeq. */
    fun buildResponse(request: Request, response: Response): ByteArray {
        val protocol = response.protocol ?: request.protocol
        val status = response.status ?: 200
        val statusLine = response.statusText ?: statusText[status] ?: "OK"
        val body = response.body
        val headers = LinkedHashMap<String, String>(response.headers)
        request.headers["cseq"]?.let { headers["CSeq"] = it }
        headers["Content-Length"] = body.size.toString()

        val head = buildString {
            append(protocol).append(' ').append(status).append(' ').append(statusLine).append("\r\n")
            for ((name, value) in headers) append(name).append(": ").append(value).append("\r\n")
            append("\r\n")
        }
        return head.toByteArray(Charsets.US_ASCII) + body
    }

    private fun indexOf(
        source: ByteArray,
        target: ByteArray,
        start: Int,
        end: Int,
    ): Int? {
        if (target.isEmpty()) return start
        val first = target[0]
        for (index in start..end - target.size) {
            if (source[index] == first && matches(source, index, target)) return index
        }
        return null
    }

    private fun matches(source: ByteArray, offset: Int, target: ByteArray): Boolean {
        for (index in target.indices) {
            if (source[offset + index] != target[index]) return false
        }
        return true
    }
}
