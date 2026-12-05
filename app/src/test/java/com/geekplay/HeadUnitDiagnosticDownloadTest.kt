package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

class HeadUnitDiagnosticDownloadTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun servesOnlyTheRequestedSnapshotAndStopsOnClose() {
        val body = "GeekPlay session log\n=== CarPlay ===\nUSB transport failed: no accessory stream\n"
        val file = temporary.newFile().apply { writeText(body) }
        val ip = InetAddress.getByName("127.0.0.1") as Inet4Address
        val endpoint = HeadUnitDiagnosticDownload(ip, file).use { download ->
            val url = URL(download.url)
            assertTrue("Expected a five-character download code", url.path.matches(Regex("/[a-z2-9]{5}")))
            val valid = request(url, "GET", url.path)
            assertTrue(valid.startsWith("HTTP/1.1 200 OK\r\n"))
            assertTrue(valid.contains("Content-Disposition: attachment; filename=$SESSION_LOG_FILENAME\r\n"))
            assertEquals(body, valid.substringAfter("\r\n\r\n"))
            val wrongCode = url.path.dropLast(1) + if (url.path.last() == '2') '3' else '2'
            listOf("POST" to url.path, "GET" to "/", "GET" to wrongCode, "GET" to "${url.path}/other").forEach { (method, path) ->
                val response = request(url, method, path)
                assertTrue(response.startsWith("HTTP/1.1 404 Not Found\r\n"))
                assertEquals("", response.substringAfter("\r\n\r\n"))
            }
            url
        }
        assertTrue(runCatching { request(endpoint, "GET", endpoint.path) }.isFailure)
    }

    private fun request(url: URL, method: String, path: String): String = Socket().use { socket ->
        socket.connect(InetSocketAddress(url.host, url.port), 2_000)
        socket.soTimeout = 2_000
        socket.getOutputStream().write("$method $path HTTP/1.1\r\nHost: ${url.host}\r\n\r\n".toByteArray())
        socket.getInputStream().bufferedReader().readText()
    }
}
