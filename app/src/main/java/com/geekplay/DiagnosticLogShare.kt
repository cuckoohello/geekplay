package com.geekplay

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Exports one session log with the device addresses and credentials masked. */
internal object DiagnosticLogShare {
    private val MAC_ADDRESS = Regex("(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}")
    private val SECRET_VALUE = Regex(
        "(?i)\\b(password|passwd|psk|wifi_password|pin|pairing_code)\\s*[=:]\\s*[^\\s,;]+",
    )

    fun redact(text: String): String = text
        .replace(MAC_ADDRESS) { match ->
            val parts = match.value.split(':')
            "${parts[0]}:${parts[1]}:**:**:${parts[4]}:${parts[5]}"
        }
        .replace(SECRET_VALUE) { match -> "${match.groupValues[1]}=<redacted>" }

    fun compose(header: String?, log: String): String = buildString {
        if (!header.isNullOrBlank()) {
            append(header)
            append("\n\n")
        }
        append(log)
    }

    fun writeSanitized(context: Context, source: File, header: String? = null): File? {
        if (!source.isFile) return null
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(directory, "geekplay-diagnostics-$stamp.log")
        return runCatching {
            target.writeText(redact(compose(header, source.readText())))
            target
        }.getOrNull()
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.updates",
            file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
