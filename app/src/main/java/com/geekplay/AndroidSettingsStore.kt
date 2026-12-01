package com.geekplay

import android.content.Context
import android.util.AtomicFile
import com.geekplay.configuration.SettingsDocument
import com.geekplay.configuration.SettingsDocumentCodec
import com.geekplay.configuration.ProtocolSettingsRegistration
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal interface SettingsPersistence {
    fun load(): SettingsDocument
    fun save(value: SettingsDocument)
}

/** Atomic product/protocol persistence. Legacy preference files are read once and left intact. */
internal class AndroidSettingsStore(
    context: Context,
    private val defaults: SettingsDocument,
    private val registrations: List<ProtocolSettingsRegistration<*>>,
    private val migrateLegacy: (SettingsDocument) -> SettingsDocument = { it },
    private val repair: (SettingsDocument) -> SettingsDocument = { it },
) : SettingsPersistence {
    private val app = context.applicationContext
    private val file = AtomicFile(File(app.filesDir, "settings.json"))
    private val codec = SettingsDocumentCodec(defaults, registrations)
    var discardedPaths: List<String> = emptyList()
        private set

    @Synchronized
    override fun load(): SettingsDocument {
        val stored = try { file.openRead() } catch (_: java.io.FileNotFoundException) { null }
        if (stored == null) {
            val product = app.getSharedPreferences("geekplay_v1_product_settings", Context.MODE_PRIVATE).all
            val protocols = registrations.associate { registration ->
                registration.protocolId.value to app.getSharedPreferences(
                    "geekplay_v1_protocol_settings_${registration.protocolId.value}", Context.MODE_PRIVATE,
                ).all
            }
            val decoded = codec.decode(mapOf("product" to product, "protocols" to protocols))
            discardedPaths = decoded.discardedPaths
            return repair(migrateLegacy(decoded.document)).also(::save)
        }
        if (file.baseFile.length() > MAX_BYTES) {
            stored.close()
            return preserveOversizedDocument()
        }
        val bytes = stored.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_BYTES) throw IOException("Settings document exceeds limit")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val values = try {
            JSONObject(String(bytes, Charsets.UTF_8)).toMap()
        } catch (_: org.json.JSONException) {
            backup(bytes)
            discardedPaths = listOf("document")
            return defaults.also(::save)
        }
        val decoded = codec.decode(values)
        discardedPaths = decoded.discardedPaths
        val repaired = repair(decoded.document)
        if (decoded.discardedPaths.isNotEmpty() || repaired != decoded.document ||
            values["schemaVersion"] != SettingsDocumentCodec.CURRENT_VERSION
        ) {
            backup(bytes)
            save(repaired)
        }
        return repaired
    }

    @Synchronized
    override fun save(value: SettingsDocument) {
        val document = codec.encode(value)
        require(codec.schema.accepts(document)) { "Settings do not match the product schema" }
        val bytes = toJsonValue(document).toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "Settings document exceeds limit" }
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    fun schemaJson(): String = (toJsonValue(codec.jsonSchema()) as JSONObject).toString(2)

    private fun backup(bytes: ByteArray) {
        val destination = File(app.filesDir, "settings.pre-migration.json")
        if (destination.exists()) return
        destination.outputStream().use { it.write(bytes); it.fd.sync() }
    }

    private fun preserveOversizedDocument(): SettingsDocument {
        val original = file.baseFile
        val backup = File.createTempFile("settings.oversized-", ".json", app.filesDir)
        if (!original.renameTo(backup)) {
            backup.delete()
            throw IOException("Could not preserve oversized settings document")
        }
        discardedPaths = listOf("document")
        try {
            save(defaults)
        } catch (error: Throwable) {
            backup.renameTo(original)
            throw error
        }
        return defaults
    }

    private companion object { const val MAX_BYTES = 512 * 1_024 }
}

private fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { key ->
    when (val value = get(key)) {
        JSONObject.NULL -> null
        is JSONObject -> value.toMap()
        is JSONArray -> (0 until value.length()).map(value::get)
        else -> value
    }
}

private fun toJsonValue(value: Any?): Any = when (value) {
    is Map<*, *> -> JSONObject().also { output -> value.forEach { (key, item) -> output.put(key as String, toJsonValue(item)) } }
    is Iterable<*> -> JSONArray().also { output -> value.forEach { output.put(toJsonValue(it)) } }
    null -> JSONObject.NULL
    else -> value
}
