package com.geekplay.orchestration

import com.geekplay.iap2.wire.Iap2Frame
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Session-owned parser for incremental iAP2 route guidance messages. */
internal class Iap2NavigationGuidanceController(
    private val sink: NavigationGuidanceSink,
    private val nanoTime: () -> Long = System::nanoTime,
) : Closeable {
    private data class Maneuver(
        val code: Int,
        val leftHandTraffic: Boolean,
        val nextRoad: String,
    )

    private val closed = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "iap2-navigation-guidance").apply { isDaemon = true }
    }
    private val maneuvers = mutableMapOf<Int, Maneuver>()
    private var routeActive = false
    private var activeIndex = -1
    private var distanceMeters = 0L
    private var currentRoad = ""
    private var remainingSeconds = 0L
    private var remainingMeters = 0L
    private var emptyListSinceNanos: Long? = null
    private var lastRouteUpdateNanos: Long? = null
    private var arrivalStartedNanos: Long? = null

    init {
        worker.scheduleWithFixedDelay(
            ::tickSafely,
            STALE_CHECK_MILLIS,
            STALE_CHECK_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    fun accept(frame: Iap2Frame) {
        if (
            frame.messageId != ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != ROUTE_GUIDANCE_MANEUVER_UPDATE
        ) {
            return
        }
        if (closed.get()) return
        try {
            worker.execute {
                if (closed.get() || !validTlvs(frame.payload)) return@execute
                runCatching {
                    when (frame.messageId) {
                        ROUTE_GUIDANCE_UPDATE -> acceptRoute(frame.payload)
                        ROUTE_GUIDANCE_MANEUVER_UPDATE -> acceptManeuver(frame.payload)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Session teardown won the race.
        }
    }

    private fun acceptRoute(data: ByteArray) {
        lastRouteUpdateNanos = nanoTime()
        var state: Int? = null
        var firstManeuver: Int? = null
        var listPresent = false
        forEachTlv(data) { type, offset, length ->
            when {
                type == 0x01 && length >= 1 -> state = data[offset].toInt() and 0xff
                type == 0x03 -> currentRoad = utf8(data, offset, length)
                type == 0x06 && length >= 8 -> remainingSeconds = u64(data, offset)
                type == 0x07 && length >= 4 -> remainingMeters = u32(data, offset)
                type == 0x0a && length >= 4 -> distanceMeters = u32(data, offset)
                type == 0x0d -> {
                    listPresent = true
                    if (length >= 2) firstManeuver = u16(data, offset)
                }
            }
        }

        when (state) {
            ROUTE_ARRIVED -> {
                if (!arrivalActive()) {
                    val wasActive = routeActive
                    resetRoute()
                    if (wasActive) {
                        arrivalStartedNanos = nanoTime()
                        sink.showArrival()
                    }
                }
                return
            }
            ROUTE_NOT_SET -> {
                if (!arrivalActive()) clear()
                return
            }
        }

        if (listPresent && firstManeuver == null) {
            if (emptyListSinceNanos == null) emptyListSinceNanos = nanoTime()
        } else if (firstManeuver != null) {
            emptyListSinceNanos = null
            activeIndex = requireNotNull(firstManeuver)
            routeActive = true
            arrivalStartedNanos = null
        }
        if (state != null) {
            routeActive = true
            arrivalStartedNanos = null
        }
        publishCurrent()
    }

    private fun acceptManeuver(data: ByteArray) {
        var index: Int? = null
        var code: Int? = null
        var leftHandTraffic = false
        var nextRoad = ""
        forEachTlv(data) { type, offset, length ->
            when {
                type == 0x01 && length >= 2 -> index = u16(data, offset)
                type == 0x03 && length >= 1 -> code = data[offset].toInt() and 0xff
                type == 0x04 -> nextRoad = utf8(data, offset, length)
                type == 0x08 && length >= 1 -> {
                    leftHandTraffic = (data[offset].toInt() and 0xff) == 1
                }
            }
        }
        if (index != null && code != null) {
            maneuvers[requireNotNull(index)] =
                Maneuver(requireNotNull(code), leftHandTraffic, nextRoad)
        }
        publishCurrent()
    }

    private fun publishCurrent() {
        val guidance = current() ?: return
        sink.showGuidance(guidance)
    }

    private fun current(): NavigationGuidance? {
        if (!routeActive || activeIndex < 0) return null
        val updated = lastRouteUpdateNanos ?: return null
        val now = nanoTime()
        if (now - updated >= STALE_ROUTE_NANOS) return null
        val emptySince = emptyListSinceNanos
        if (emptySince != null && now - emptySince >= EMPTY_LIST_HIDE_NANOS) return null
        val maneuver = maneuvers[activeIndex] ?: return null
        return NavigationGuidance(
            maneuver = appleManeuver(maneuver.code, maneuver.leftHandTraffic),
            roundaboutExit =
                if (maneuver.code in 28..46) maneuver.code - 27 else 0,
            nextRoad = maneuver.nextRoad.ifEmpty { currentRoad },
            distanceToNextManeuverMeters = distanceMeters.coerceAtLeast(0),
            remainingDistanceMeters = remainingMeters.coerceAtLeast(0),
            remainingTimeSeconds = remainingSeconds.coerceAtLeast(0),
        )
    }

    private fun appleManeuver(code: Int, leftHandTraffic: Boolean): NavigationManeuver {
        if (code in 28..46) {
            return if (leftHandTraffic) {
                NavigationManeuver.ENTER_LEFT_ROUNDABOUT
            } else {
                NavigationManeuver.ENTER_ROUNDABOUT
            }
        }
        return when (code) {
            1, 20 -> NavigationManeuver.TURN_LEFT
            2, 21 -> NavigationManeuver.TURN_RIGHT
            3 -> NavigationManeuver.STRAIGHT
            4, 18, 26 ->
                if (leftHandTraffic) NavigationManeuver.U_TURN_RIGHT
                else NavigationManeuver.U_TURN_LEFT
            5, 8, 9, 15, 16, 17, 51 -> NavigationManeuver.KEEP_DIRECTION
            6, 19 ->
                if (leftHandTraffic) NavigationManeuver.ENTER_LEFT_ROUNDABOUT
                else NavigationManeuver.ENTER_ROUNDABOUT
            7 ->
                if (leftHandTraffic) NavigationManeuver.EXIT_LEFT_ROUNDABOUT
                else NavigationManeuver.EXIT_ROUNDABOUT
            10, 12, 24, 25, 27 -> NavigationManeuver.DESTINATION
            13, 22, 49, 52 -> NavigationManeuver.SLIGHT_LEFT
            14, 23, 50, 53 -> NavigationManeuver.SLIGHT_RIGHT
            47 -> NavigationManeuver.SHARP_LEFT
            48 -> NavigationManeuver.SHARP_RIGHT
            else -> NavigationManeuver.CURRENT_POSITION
        }
    }

    private fun tickSafely() {
        if (closed.get()) return
        runCatching {
            when {
                arrivalActive() -> sink.showArrival()
                current() == null -> sink.clear()
                else -> publishCurrent()
            }
        }
    }

    private fun arrivalActive(): Boolean {
        val started = arrivalStartedNanos ?: return false
        if (nanoTime() - started < ARRIVAL_HOLD_NANOS) return true
        arrivalStartedNanos = null
        return false
    }

    private fun clear() {
        resetRoute()
        arrivalStartedNanos = null
        sink.clear()
    }

    private fun resetRoute() {
        routeActive = false
        activeIndex = -1
        distanceMeters = 0
        currentRoad = ""
        remainingSeconds = 0
        remainingMeters = 0
        emptyListSinceNanos = null
        lastRouteUpdateNanos = null
        maneuvers.clear()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        worker.shutdownNow()
        runCatching { sink.clear() }
    }

    private inline fun forEachTlv(
        data: ByteArray,
        block: (type: Int, valueOffset: Int, valueLength: Int) -> Unit,
    ) {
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
        private const val STALE_CHECK_MILLIS = 1_000L
        private const val STALE_ROUTE_NANOS = 30_000_000_000L
        private const val EMPTY_LIST_HIDE_NANOS = 3_000_000_000L
        private const val ARRIVAL_HOLD_NANOS = 5_000_000_000L
    }
}
