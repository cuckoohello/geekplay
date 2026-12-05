package com.geekplay

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal class DiagnosticReportUpload(private val endpoint: URL) {
    fun submit(requestId: UUID, description: String, email: String?, log: String?): String {
        val payload = JSONObject().apply {
            put("schemaVersion", 1)
            put("requestId", requestId.toString())
            put("description", description)
            put("email", email)
            put("sessionLog", log)
        }.toString().toByteArray(Charsets.UTF_8)
        val connection = endpoint.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 6_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            if (connection.responseCode != HttpURLConnection.HTTP_CREATED) throw IOException("Report not accepted")
            val body = connection.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(256)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > 512) throw IOException("Invalid report receipt")
                    bytes.write(buffer, 0, count)
                }
                bytes.toString(Charsets.UTF_8.name())
            }
            return JSONObject(body).getString("reportId").takeIf(REPORT_ID::matches)
                ?: throw IOException("Invalid report number")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private val REPORT_ID = Regex("GP-[0-9A-F]{16}")

        fun configured(): DiagnosticReportUpload? = BuildConfig.DIAGNOSTIC_REPORT_URL
            .takeIf(String::isNotEmpty)?.let { DiagnosticReportUpload(URL(it)) }
    }
}
