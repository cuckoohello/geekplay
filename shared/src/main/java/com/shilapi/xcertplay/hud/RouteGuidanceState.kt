package com.shilapi.xcertplay.hud

internal data class RouteGuidance(
    val distanceToNextManeuverMeters: Int,
    val maneuverType: Int,
    val drivingSide: Int,
    val road: String = "",
    val remainingSeconds: Long? = null,
    val remainingMeters: Long? = null,
    val arrivalEpochSeconds: Long? = null,
)

internal enum class RouteGuidanceChange {
    NONE,
    GUIDANCE,
    ARRIVED,
    CLEAR,
}

/** Combines the incremental 0x5201 and 0x5202 iAP2 route-guidance messages. */
internal class RouteGuidanceState(private val nanoTime: () -> Long = System::nanoTime) {
    private data class Maneuver(val type: Int, val drivingSide: Int, val afterRoad: String)

    private val maneuvers = mutableMapOf<Int, Maneuver>()
    private var routeActive = false
    private var activeIndex = -1
    private var distanceMeters = 0
    private var currentRoad = ""
    private var arrivalEpochSeconds: Long? = null
    private var remainingSeconds: Long? = null
    private var remainingMeters: Long? = null
    private var emptyListSinceNs: Long? = null
    private var lastRouteUpdateNs: Long? = null
    private var arrivalStartedNs: Long? = null

    fun accept(messageId: Int, payload: ByteArray): RouteGuidanceChange {
        if (!validTlvs(payload)) return RouteGuidanceChange.NONE
        return when (messageId) {
            ROUTE_GUIDANCE_UPDATE -> parseRouteUpdate(payload)
            ROUTE_GUIDANCE_MANEUVER_UPDATE -> parseManeuverUpdate(payload)
            else -> RouteGuidanceChange.NONE
        }
    }

    fun current(): RouteGuidance? {
        val maneuver = activeManeuver() ?: return null
        return RouteGuidance(
            distanceToNextManeuverMeters = distanceMeters,
            maneuverType = maneuver.type,
            drivingSide = maneuver.drivingSide,
            road = maneuver.afterRoad.ifEmpty { currentRoad },
            remainingSeconds = remainingSeconds,
            remainingMeters = remainingMeters,
            arrivalEpochSeconds = arrivalEpochSeconds,
        )
    }

    fun arrivalActive(): Boolean {
        val started = arrivalStartedNs ?: return false
        if (nanoTime() - started < ARRIVAL_HOLD_NS) return true
        arrivalStartedNs = null
        return false
    }

    fun clear(): Boolean {
        val wasActive = routeActive || arrivalStartedNs != null
        resetGuidance()
        arrivalStartedNs = null
        return wasActive
    }

    private fun resetGuidance() {
        routeActive = false
        activeIndex = -1
        distanceMeters = 0
        currentRoad = ""
        arrivalEpochSeconds = null
        remainingSeconds = null
        remainingMeters = null
        emptyListSinceNs = null
        lastRouteUpdateNs = null
        maneuvers.clear()
    }

    private fun activeManeuver(): Maneuver? {
        if (!routeActive || activeIndex < 0) return null
        val updated = lastRouteUpdateNs ?: return null
        val now = nanoTime()
        if (now - updated >= STALE_ROUTE_NS) return null
        val emptySince = emptyListSinceNs
        if (emptySince != null && now - emptySince >= EMPTY_LIST_HIDE_NS) return null
        return maneuvers[activeIndex]
    }

    private fun parseRouteUpdate(data: ByteArray): RouteGuidanceChange {
        lastRouteUpdateNs = nanoTime()
        var state: Int? = null
        var distance: Int? = null
        var firstManeuver: Int? = null
        var listPresent = false
        forEachTlv(data) { type, value, valueLength ->
            when {
                type == 0x01 && valueLength >= 1 -> state = data[value].toInt() and 0xff
                type == 0x03 -> currentRoad = utf8(data, value, valueLength)
                type == 0x05 && valueLength >= 8 ->
                    arrivalEpochSeconds = u64(data, value).takeIf { it > 0 }
                type == 0x06 && valueLength >= 8 ->
                    remainingSeconds = u64(data, value).takeIf { it >= 0 }
                type == 0x07 && valueLength >= 4 -> remainingMeters = u32(data, value)
                type == 0x0a && valueLength >= 4 -> {
                    distance = u32(data, value).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
                type == 0x0d -> {
                    listPresent = true
                    if (valueLength >= 2) firstManeuver = u16(data, value)
                }
            }
        }

        if (state == ROUTE_ARRIVED) {
            if (arrivalActive()) return RouteGuidanceChange.NONE
            val wasActive = routeActive
            resetGuidance()
            if (!wasActive) return RouteGuidanceChange.NONE
            arrivalStartedNs = nanoTime()
            return RouteGuidanceChange.ARRIVED
        }
        if (state == ROUTE_NOT_SET) {
            val arrivalWasPending = arrivalStartedNs != null
            if (arrivalActive()) return RouteGuidanceChange.NONE
            return if (clear() || arrivalWasPending) {
                RouteGuidanceChange.CLEAR
            } else {
                RouteGuidanceChange.NONE
            }
        }
        if (listPresent && firstManeuver == null) {
            if (emptyListSinceNs == null) emptyListSinceNs = nanoTime()
            return RouteGuidanceChange.NONE
        }
        if (firstManeuver != null) emptyListSinceNs = null
        if (state != null) {
            arrivalStartedNs = null
            routeActive = true
        }
        if (firstManeuver != null) {
            arrivalStartedNs = null
            activeIndex = firstManeuver!!
            routeActive = true
        }
        if (distance != null) distanceMeters = distance!!.coerceAtLeast(0)
        return if (current() != null) RouteGuidanceChange.GUIDANCE else RouteGuidanceChange.NONE
    }

    private fun parseManeuverUpdate(data: ByteArray): RouteGuidanceChange {
        var index: Int? = null
        var type: Int? = null
        var drivingSide = 0
        var afterRoad = ""
        forEachTlv(data) { id, value, valueLength ->
            when {
                id == 0x01 && valueLength >= 2 -> index = u16(data, value)
                id == 0x03 && valueLength >= 1 -> type = data[value].toInt() and 0xff
                id == 0x04 -> afterRoad = utf8(data, value, valueLength)
                id == 0x08 && valueLength >= 1 -> drivingSide = data[value].toInt() and 0xff
            }
        }
        if (index != null && type != null) {
            maneuvers[index!!] = Maneuver(type!!, drivingSide, afterRoad)
        }
        return if (current() != null) RouteGuidanceChange.GUIDANCE else RouteGuidanceChange.NONE
    }

    private inline fun forEachTlv(data: ByteArray, block: (Int, Int, Int) -> Unit) {
        var offset = 0
        while (offset < data.size) {
            val length = u16(data, offset)
            block(u16(data, offset + 2), offset + TLV_HEADER_BYTES, length - TLV_HEADER_BYTES)
            offset += length
        }
    }

    private fun validTlvs(data: ByteArray): Boolean {
        var offset = 0
        while (offset < data.size) {
            if (offset + TLV_HEADER_BYTES > data.size) return false
            val length = u16(data, offset)
            if (length < TLV_HEADER_BYTES || length > data.size - offset) return false
            offset += length
        }
        return offset == data.size
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    private fun u32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xff) shl 24) or
            ((data[offset + 1].toLong() and 0xff) shl 16) or
            ((data[offset + 2].toLong() and 0xff) shl 8) or
            (data[offset + 3].toLong() and 0xff)

    private fun u64(data: ByteArray, offset: Int): Long =
        (u32(data, offset) shl 32) or u32(data, offset + 4)

    private fun utf8(data: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, Charsets.UTF_8).trim()
    }

    companion object {
        const val ROUTE_GUIDANCE_UPDATE = 0x5201
        const val ROUTE_GUIDANCE_MANEUVER_UPDATE = 0x5202
        private const val ROUTE_NOT_SET = 0
        private const val ROUTE_ARRIVED = 2
        private const val TLV_HEADER_BYTES = 4
        private const val STALE_ROUTE_NS = 30_000_000_000L
        private const val EMPTY_LIST_HIDE_NS = 3_000_000_000L
        private const val ARRIVAL_HOLD_NS = 5_000_000_000L
    }
}
