package com.geekplay.usage

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.util.UUID

internal enum class UsageProtocol(val wireName: String) {
    CARPLAY("carplay"),
    CARLIFE("carlife"),
}

internal data class UsageDevice(
    val versionCode: Int,
    val androidApi: Int,
    val profileId: String?,
    val manufacturer: String?,
    val brand: String?,
    val model: String?,
    val device: String?,
    val product: String?,
    val screenWidth: Int?,
    val screenHeight: Int?,
    val densityDpi: Int?,
) {
    fun toJson() = JSONObject().apply {
        put("versionCode", versionCode)
        put("androidApi", androidApi)
        put("profileId", profileId)
        put("manufacturer", manufacturer)
        put("brand", brand)
        put("model", model)
        put("device", device)
        put("product", product)
        put("screenWidth", screenWidth)
        put("screenHeight", screenHeight)
        put("densityDpi", densityDpi)
    }

    companion object {
        private val buildLabelPattern = Regex("[\\p{L}\\p{M}\\p{N} ._()+-]+")

        fun buildLabel(raw: String): String? = raw.trim().takeIf {
            it.length in 1..64 && buildLabelPattern.matches(it)
        }

        fun fromJson(json: JSONObject) = UsageDevice(
            versionCode = json.getInt("versionCode"),
            androidApi = json.getInt("androidApi"),
            profileId = json.optString("profileId").ifEmpty { null },
            manufacturer = buildLabel(json.optString("manufacturer")),
            brand = buildLabel(json.optString("brand")),
            model = buildLabel(json.optString("model")),
            device = buildLabel(json.optString("device")),
            product = buildLabel(json.optString("product")),
            screenWidth = json.positiveInt("screenWidth"),
            screenHeight = json.positiveInt("screenHeight"),
            densityDpi = json.positiveInt("densityDpi"),
        )

        private fun JSONObject.positiveInt(key: String) = optInt(key).takeIf { it > 0 }
    }
}

internal data class UsageDay(
    val date: LocalDate,
    val device: UsageDevice,
    val protocols: Set<UsageProtocol>,
) {
    fun toJson() = device.toJson().apply {
        put("date", date.toString())
        put("protocols", JSONArray(protocols.map { it.wireName }.sorted()))
    }

    companion object {
        fun fromJson(json: JSONObject): UsageDay {
            val protocols = json.getJSONArray("protocols")
            val names = (0 until protocols.length()).map(protocols::getString)
            return UsageDay(
                LocalDate.parse(json.getString("date")),
                UsageDevice.fromJson(json),
                UsageProtocol.entries.filterTo(mutableSetOf()) { it.wireName in names },
            )
        }
    }
}

internal data class UsageBatch(val installId: String, val days: List<UsageDay>) {
    fun toJson() = JSONObject()
        .put("schemaVersion", 1)
        .put("installId", installId)
        .put("days", JSONArray(days.map(UsageDay::toJson)))
}

/** Only accessed by the statistics executor. The same snapshots serve local storage and upload. */
internal class UsageJournal(path: File, private val device: () -> UsageDevice) {
    private val file = AtomicFile(path)
    private var loaded: State? = null

    fun record(today: LocalDate, protocol: UsageProtocol?) {
        if (today < EARLIEST_USAGE_DAY) return
        val state = load()
        val days = state.days.associateBy { it.day.date }.toMutableMap()
        val current = days[today]
        if (current == null) {
            days[today] = Entry(UsageDay(today, device(), setOfNotNull(protocol)), pending = true)
        } else if (protocol != null && protocol !in current.day.protocols) {
            days[today] = Entry(current.day.copy(protocols = current.day.protocols + protocol), pending = true)
        }
        save(state.copy(
            installId = state.installId ?: UUID.randomUUID().toString(),
            days = days.values.sortedBy { it.day.date }.takeLast(7),
        ))
    }

    fun pending(today: LocalDate): UsageBatch? {
        val state = load()
        if (state.lastUploadDay == today || state.installId == null) return null
        val days = state.days.filter { it.pending && it.day.date in EARLIEST_USAGE_DAY..today }.map { it.day }
        return if (days.isEmpty()) null else UsageBatch(state.installId, days)
    }

    fun acknowledge(today: LocalDate, batch: UsageBatch) {
        val state = load()
        save(state.copy(
            lastUploadDay = today,
            days = state.days.map { if (it.day in batch.days) it.copy(pending = false) else it },
        ))
    }

    fun clearDays() {
        val state = load()
        save(state.copy(days = emptyList()))
    }

    private fun load(): State {
        loaded?.let { return it }
        val bytes = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return State().also { loaded = it }
        }
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val days = json.getJSONArray("days")
        return State(
            installId = json.optString("installId").ifEmpty { null },
            lastUploadDay = json.optString("lastUploadDay").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
            days = (0 until days.length()).map { index ->
                val row = days.getJSONObject(index)
                Entry(UsageDay.fromJson(row), row.getBoolean("pending"))
            },
        ).also { loaded = it }
    }

    private fun save(next: State) {
        if (next == loaded) return
        val bytes = JSONObject()
            .put("installId", next.installId)
            .put("lastUploadDay", next.lastUploadDay?.toString())
            .put("days", JSONArray(next.days.map { it.day.toJson().put("pending", it.pending) }))
            .toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
            loaded = next
        } catch (error: java.io.IOException) {
            file.failWrite(stream)
            throw error
        }
    }

    private data class Entry(val day: UsageDay, val pending: Boolean)

    private data class State(
        val installId: String? = null,
        val lastUploadDay: LocalDate? = null,
        val days: List<Entry> = emptyList(),
    )

    private companion object {
        // Match the Worker bound so a head unit booting with an unset clock cannot poison a batch.
        val EARLIEST_USAGE_DAY: LocalDate = LocalDate.of(2014, 1, 1)
    }
}
