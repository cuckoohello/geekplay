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

internal enum class UsageMethod(val wireName: String) {
    USB("usb"),
    WIRELESS("wireless"),
}

internal enum class UsageTrigger(val wireName: String) {
    USER("user"),
    USB_ATTACH("usb-attach"),
    AUTO_START("auto-start"),
    RETRY("retry"),
}

internal enum class UsageNetworkMode(val wireName: String) {
    USB("usb"),
    WIFI_DIRECT("wifi-direct"),
    LOCAL_ONLY_HOTSPOT("local-only-hotspot"),
    HEAD_UNIT_HOTSPOT("head-unit-hotspot"),
    UNKNOWN("unknown"),
}

internal enum class UsageBackend(val wireName: String) {
    UNSPECIFIED("unspecified"),
    WIFI_DIRECT("wifi-direct"),
    LOCAL_ONLY_HOTSPOT("local-only-hotspot"),
    MANUAL_HOTSPOT("manual-hotspot"),
    OEM_PRIVATE_SOFT_AP("oem-private-softap"),
}

private val FAILURE_CODE = Regex("^[a-z][a-z0-9-]*(\\.[a-z0-9-]+){1,4}$")

private fun validFailureCode(code: String): Boolean =
    code.length <= 96 && FAILURE_CODE.matches(code)

internal data class UsageConnection(
    val protocol: UsageProtocol,
    val method: UsageMethod,
    val trigger: UsageTrigger = UsageTrigger.USER,
    val networkMode: UsageNetworkMode = UsageNetworkMode.UNKNOWN,
    val attempts: Int = 0,
    val successes: Int = 0,
    val failures: Int = 0,
    val canceled: Int = 0,
    val failureCodes: Map<String, Int> = emptyMap(),
) {
    fun toJson() = JSONObject().apply {
        put("protocol", protocol.wireName)
        put("method", method.wireName)
        put("trigger", trigger.wireName)
        put("networkMode", networkMode.wireName)
        put("attempts", attempts)
        put("successes", successes)
        put("failures", failures)
        put("canceled", canceled)
        put("failureCodes", JSONObject(failureCodes.toSortedMap()))
    }

    companion object {
        fun fromJson(json: JSONObject): UsageConnection? {
            val protocol = UsageProtocol.entries.firstOrNull { it.wireName == json.optString("protocol") }
                ?: return null
            val method = UsageMethod.entries.firstOrNull { it.wireName == json.optString("method") }
                ?: return null
            val trigger = UsageTrigger.entries.firstOrNull { it.wireName == json.optString("trigger") }
                ?: UsageTrigger.USER
            val networkMode = UsageNetworkMode.entries.firstOrNull { it.wireName == json.optString("networkMode") }
                ?: if (method == UsageMethod.USB) UsageNetworkMode.USB else UsageNetworkMode.UNKNOWN
            val codes = json.optJSONObject("failureCodes")
            val failureCodes = if (codes == null) emptyMap() else buildMap {
                codes.keys().forEach { key ->
                    val count = codes.optInt(key)
                    if (validFailureCode(key) && count > 0) put(key, count)
                }
            }
            return UsageConnection(
                protocol = protocol,
                method = method,
                trigger = trigger,
                networkMode = networkMode,
                attempts = json.optInt("attempts").coerceAtLeast(0),
                successes = json.optInt("successes").coerceAtLeast(0),
                failures = json.optInt("failures").coerceAtLeast(0),
                canceled = json.optInt("canceled").coerceAtLeast(0),
                failureCodes = failureCodes,
            )
        }
    }
}

private fun UsageConnection.withTerminalCapacity(): UsageConnection =
    if (attempts > successes + failures + canceled) {
        this
    } else {
        copy(attempts = successes + failures + canceled + 1)
    }

internal data class UsageFailureContext(
    val protocol: UsageProtocol,
    val method: UsageMethod,
    val trigger: UsageTrigger,
    val networkMode: UsageNetworkMode,
    val backend: UsageBackend,
    val failureCode: String,
    val failures: Int,
) {
    fun toJson() = JSONObject().apply {
        put("protocol", protocol.wireName)
        put("method", method.wireName)
        put("trigger", trigger.wireName)
        put("networkMode", networkMode.wireName)
        put("backend", backend.wireName)
        put("failureCode", failureCode)
        put("failures", failures)
    }

    companion object {
        fun fromJson(json: JSONObject): UsageFailureContext? {
            val protocol = UsageProtocol.entries.firstOrNull { it.wireName == json.optString("protocol") }
                ?: return null
            val method = UsageMethod.entries.firstOrNull { it.wireName == json.optString("method") }
                ?: return null
            val trigger = UsageTrigger.entries.firstOrNull { it.wireName == json.optString("trigger") }
                ?: return null
            val networkMode = UsageNetworkMode.entries.firstOrNull { it.wireName == json.optString("networkMode") }
                ?: return null
            val backend = UsageBackend.entries.firstOrNull { it.wireName == json.optString("backend") }
                ?: return null
            val failureCode = json.optString("failureCode")
            if (!validFailureCode(failureCode)) return null
            return UsageFailureContext(
                protocol = protocol,
                method = method,
                trigger = trigger,
                networkMode = networkMode,
                backend = backend,
                failureCode = failureCode,
                failures = json.optInt("failures").coerceAtLeast(0),
            )
        }
    }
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
    val connections: List<UsageConnection> = emptyList(),
    val failureContexts: List<UsageFailureContext> = emptyList(),
) {
    fun toJson() = device.toJson().apply {
        put("date", date.toString())
        put("protocols", JSONArray(protocols.map { it.wireName }.sorted()))
        put("connections", JSONArray(
            connections.sortedWith(compareBy({ it.protocol.wireName }, { it.method.wireName }, { it.trigger.wireName }, { it.networkMode.wireName }))
                .map(UsageConnection::toJson),
        ))
        put("failureContexts", JSONArray(
            failureContexts.sortedWith(compareBy(
                { it.protocol.wireName }, { it.method.wireName }, { it.trigger.wireName },
                { it.networkMode.wireName }, { it.backend.wireName }, { it.failureCode },
            )).map(UsageFailureContext::toJson),
        ))
    }

    companion object {
        fun fromJson(json: JSONObject): UsageDay {
            val protocols = json.getJSONArray("protocols")
            val names = (0 until protocols.length()).map(protocols::getString)
            val connections = json.optJSONArray("connections")
            val failureContexts = json.optJSONArray("failureContexts")
            return UsageDay(
                LocalDate.parse(json.getString("date")),
                UsageDevice.fromJson(json),
                UsageProtocol.entries.filterTo(mutableSetOf()) { it.wireName in names },
                connections?.let { array ->
                    (0 until array.length()).mapNotNull { UsageConnection.fromJson(array.getJSONObject(it)) }
                }.orEmpty(),
                failureContexts?.let { array ->
                    (0 until array.length()).mapNotNull { UsageFailureContext.fromJson(array.getJSONObject(it)) }
                }.orEmpty(),
            )
        }
    }
}

internal data class UsageBatch(val installId: String, val days: List<UsageDay>) {
    fun toJson() = JSONObject()
        .put("schemaVersion", 3)
        .put("installId", installId)
        .put("days", JSONArray(days.map(UsageDay::toJson)))
}

/** Only accessed by the statistics executor. The same snapshots serve local storage and upload. */
internal class UsageJournal(path: File, private val device: () -> UsageDevice) {
    private val file = AtomicFile(path)
    private var loaded: State? = null

    fun recordActivity(today: LocalDate) {
        if (today < EARLIEST_USAGE_DAY) return
        val state = load()
        val currentDevice = device()
        val existing = state.days.firstOrNull { it.day.date == today }
        if (existing != null) {
            if (existing.day.device == currentDevice) return
            save(state.copy(
                days = state.days.map {
                    if (it.day.date == today) {
                        it.copy(day = it.day.copy(device = currentDevice), pending = true)
                    } else {
                        it
                    }
                },
            ))
            return
        }
        save(state.copy(
            installId = state.installId ?: UUID.randomUUID().toString(),
            days = (state.days + Entry(UsageDay(today, currentDevice, emptySet()), pending = true))
                .sortedBy { it.day.date }.takeLast(7),
        ))
    }

    fun recordAttempt(
        today: LocalDate,
        protocol: UsageProtocol,
        method: UsageMethod,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) = updateConnection(today, protocol, method, trigger, networkMode) {
        it.copy(attempts = it.attempts + 1)
    }

    fun recordSuccess(
        today: LocalDate,
        protocol: UsageProtocol,
        method: UsageMethod,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) = updateConnection(today, protocol, method, trigger, networkMode) {
        val current = it.withTerminalCapacity()
        current.copy(successes = current.successes + 1)
    }

    fun recordCanceled(
        today: LocalDate,
        protocol: UsageProtocol,
        method: UsageMethod,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
    ) = updateConnection(today, protocol, method, trigger, networkMode) {
        val current = it.withTerminalCapacity()
        current.copy(canceled = current.canceled + 1)
    }

    fun recordFailure(
        today: LocalDate,
        protocol: UsageProtocol,
        method: UsageMethod,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
        backend: UsageBackend,
        failureCode: String?,
    ) {
        if (today < EARLIEST_USAGE_DAY) return
        val code = failureCode?.takeIf(::validFailureCode) ?: "${protocol.wireName}.unknown"
        updateDay(today) { day ->
            val connections = day.connections.toMutableList()
            val index = connections.indexOfFirst {
                it.protocol == protocol && it.method == method &&
                    it.trigger == trigger && it.networkMode == networkMode
            }
            val existing = if (index >= 0) connections[index] else
                UsageConnection(protocol, method, trigger, networkMode)
            val current = existing.withTerminalCapacity()
            val updated = current.copy(
                failures = current.failures + 1,
                failureCodes = current.failureCodes + (code to (current.failureCodes[code] ?: 0) + 1),
            )
            if (index >= 0) connections[index] = updated else connections += updated
            val contexts = day.failureContexts.toMutableList()
            val contextIndex = contexts.indexOfFirst {
                it.protocol == protocol && it.method == method && it.trigger == trigger &&
                    it.networkMode == networkMode && it.backend == backend && it.failureCode == code
            }
            if (contextIndex >= 0) {
                contexts[contextIndex] = contexts[contextIndex].copy(failures = contexts[contextIndex].failures + 1)
            } else {
                contexts += UsageFailureContext(protocol, method, trigger, networkMode, backend, code, 1)
            }
            day.copy(
                protocols = day.protocols + protocol,
                connections = connections,
                failureContexts = contexts,
            )
        }
    }

    fun pending(today: LocalDate): UsageBatch? {
        val state = load()
        if (state.installId == null) return null
        val days = state.days.filter { it.pending && it.day.date in EARLIEST_USAGE_DAY..today }.map { it.day }
        return if (days.isEmpty()) null else UsageBatch(state.installId, days)
    }

    fun acknowledge(batch: UsageBatch) {
        val state = load()
        save(state.copy(
            days = state.days.map { if (it.day in batch.days) it.copy(pending = false) else it },
        ))
    }

    fun clearDays() {
        val state = load()
        save(state.copy(days = emptyList()))
    }

    private fun updateConnection(
        today: LocalDate,
        protocol: UsageProtocol,
        method: UsageMethod,
        trigger: UsageTrigger,
        networkMode: UsageNetworkMode,
        transform: (UsageConnection) -> UsageConnection,
    ) = updateDay(today) { day ->
        val connections = day.connections.toMutableList()
        val index = connections.indexOfFirst {
            it.protocol == protocol && it.method == method &&
                it.trigger == trigger && it.networkMode == networkMode
        }
        val existing = if (index >= 0) connections[index] else
            UsageConnection(protocol, method, trigger, networkMode)
        val updated = transform(existing)
        if (index >= 0) connections[index] = updated else connections += updated
        day.copy(protocols = day.protocols + protocol, connections = connections)
    }

    private fun updateDay(today: LocalDate, transform: (UsageDay) -> UsageDay) {
        if (today < EARLIEST_USAGE_DAY) return
        val state = load()
        val days = state.days.associateBy { it.day.date }.toMutableMap()
        val current = days[today] ?: Entry(UsageDay(today, device(), emptySet()), pending = false)
        days[today] = Entry(transform(current.day), pending = true)
        save(state.copy(
            installId = state.installId ?: UUID.randomUUID().toString(),
            days = days.values.sortedBy { it.day.date }.takeLast(7),
        ))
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
        val days: List<Entry> = emptyList(),
    )

    private companion object {
        // Match the Worker bound so a head unit booting with an unset clock cannot poison a batch.
        val EARLIEST_USAGE_DAY: LocalDate = LocalDate.of(2014, 1, 1)
    }
}
