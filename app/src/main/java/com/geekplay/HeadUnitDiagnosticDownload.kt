package com.geekplay

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/** Serves one already sanitized file, only for the lifetime of the download dialog. */
internal class HeadUnitDiagnosticDownload(
    address: Inet4Address,
    private val snapshot: File,
) : Closeable {
    private val path = buildString {
        append('/')
        repeat(LINK_CODE_LENGTH) { append(LINK_ALPHABET[linkRandom.nextInt(LINK_ALPHABET.length)]) }
    }
    private val server = ServerSocket().apply {
        try {
            bind(InetSocketAddress(address, 0), 2)
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }
    private var client: Socket? = null
    val url = "http://${address.hostAddress}:${server.localPort}$path"

    init {
        thread(name = "GeekPlay diagnostic download", isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use {
                        synchronized(this) {
                            if (server.isClosed) return@thread
                            client = socket
                        }
                        try {
                            serve(socket)
                        } catch (_: IOException) {
                            // A disconnected phone must not end the download offer.
                        } finally {
                            synchronized(this) { client = null }
                        }
                    }
                }
            } catch (_: IOException) {
                // Closing the listener unblocks accept().
            } finally {
                close()
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val deadline = System.nanoTime() + 2_000_000_000L
        val header = StringBuilder()
        while (header.length < 4096) {
            val left = deadline - System.nanoTime()
            if (left <= 0) return
            socket.soTimeout = (left / 1_000_000L).toInt().coerceAtLeast(1)
            val byte = input.read()
            if (byte == -1) return
            header.append(byte.toChar())
            if (header.endsWith("\r\n\r\n")) {
                val request = header.substring(0, header.indexOf("\r\n"))
                val response = socket.getOutputStream()
                if (request != "GET $path HTTP/1.1" && request != "GET $path HTTP/1.0") {
                    response.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    return
                }
                snapshot.inputStream().use { file ->
                    response.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                        "Content-Type: text/plain; charset=utf-8\r\nContent-Disposition: attachment; filename=$SESSION_LOG_FILENAME\r\n" +
                        "X-Content-Type-Options: nosniff\r\nContent-Length: ${file.channel.size()}\r\n\r\n").toByteArray())
                    file.copyTo(response)
                }
                return
            }
        }
    }

    @Synchronized
    override fun close() {
        runCatching { server.close() }
        runCatching { client?.close() }
    }

    private companion object {
        const val LINK_CODE_LENGTH = 5
        const val LINK_ALPHABET = "23456789abcdefghjkmnpqrstuvwxyz"
        val linkRandom = SecureRandom()
    }
}
