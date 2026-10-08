package com.shilapi.xcertplay.hud

import android.content.Context
import android.content.Intent
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class AmapNavigationInfo(
    val icon: Int,
    val roundaboutExit: Int,
    val nextRoad: String,
    val nextDistanceMeters: Long,
    val destinationDistanceMeters: Long,
    val etaSeconds: Long,
) {
    companion object {
        internal fun active(guidance: RouteGuidance): AmapNavigationInfo = AmapNavigationInfo(
            icon = AmapManeuverIcons.icon(guidance.maneuverType, guidance.drivingSide),
            roundaboutExit = AmapManeuverIcons.roundaboutExit(guidance.maneuverType),
            nextRoad = guidance.road,
            nextDistanceMeters = guidance.distanceToNextManeuverMeters.toLong(),
            destinationDistanceMeters = guidance.remainingMeters ?: 0,
            etaSeconds = guidance.remainingSeconds ?: 0,
        )
    }
}

/** Apple maneuver values mapped to the AMap in-car broadcast icon vocabulary. */
internal object AmapManeuverIcons {
    fun icon(appleType: Int, drivingSide: Int): Int {
        val leftHandTraffic = drivingSide == 1
        if (appleType in 28..46) {
            return if (leftHandTraffic) ICON_ENTER_LEFT_ROUNDABOUT else ICON_ENTER_ROUNDABOUT
        }
        return when (appleType) {
            0, 11 -> ICON_VEHICLE_SELF // No turn, start route
            1, 20 -> ICON_TURN_LEFT // Left turn, left turn at road end
            2, 21 -> ICON_TURN_RIGHT // Right turn, right turn at road end
            3 -> ICON_FORWARD // Straight
            4, 18, 26 -> if (leftHandTraffic) ICON_RIGHT_UTURN else ICON_LEFT_UTURN
            5, 8, 9, 15, 16, 17, 51 -> ICON_KEEP_DIRECTION // No exact AMap legacy icon
            6, 19 -> if (leftHandTraffic) ICON_ENTER_LEFT_ROUNDABOUT else ICON_ENTER_ROUNDABOUT
            7 -> if (leftHandTraffic) ICON_EXIT_LEFT_ROUNDABOUT else ICON_EXIT_ROUNDABOUT
            10, 12, 24, 25, 27 -> ICON_DESTINATION // Arrival state is sent separately.
            13, 22, 49, 52 -> ICON_LEFT_FRONT
            14, 23, 50, 53 -> ICON_RIGHT_FRONT
            47 -> ICON_LEFT_REAR // Sharp left
            48 -> ICON_RIGHT_REAR // Sharp right
            else -> ICON_VEHICLE_SELF
        }
    }

    fun roundaboutExit(appleType: Int): Int =
        if (appleType in 28..46) appleType - 27 else 0

    private const val ICON_VEHICLE_SELF = 1
    private const val ICON_TURN_LEFT = 2
    private const val ICON_TURN_RIGHT = 3
    private const val ICON_LEFT_FRONT = 4
    private const val ICON_RIGHT_FRONT = 5
    private const val ICON_LEFT_REAR = 6
    private const val ICON_RIGHT_REAR = 7
    private const val ICON_LEFT_UTURN = 8
    private const val ICON_FORWARD = 9
    private const val ICON_ENTER_ROUNDABOUT = 11
    private const val ICON_EXIT_ROUNDABOUT = 12
    private const val ICON_DESTINATION = 15
    private const val ICON_ENTER_LEFT_ROUNDABOUT = 17
    private const val ICON_EXIT_LEFT_ROUNDABOUT = 18
    private const val ICON_RIGHT_UTURN = 19
    private const val ICON_KEEP_DIRECTION = 20
}

interface AmapHudOutput {
    fun showGuidance(info: AmapNavigationInfo)
    fun showArrival()
    fun clear()
}

/** Publishes normalized route guidance through the implicit broadcast contract used by AMap Auto. */
class AmapHudBroadcastOutput(
    context: Context,
    private val log: (String) -> Unit,
) : AmapHudOutput {
    private val appContext = context.applicationContext
    private var showing = false
    private var arrivalShowing = false
    private var lastSent: AmapNavigationInfo? = null

    @Synchronized
    override fun showGuidance(info: AmapNavigationInfo) {
        if (info == lastSent) return
        if (arrivalShowing && !clearArrivalForNewRoute()) return
        val firstUpdate = !showing
        val previousIcon = lastSent?.icon

        if (!showing && !sendNavigationState(NAVIGATION_STARTED)) {
            return
        }
        if (!sendNavigationInfo(info)) {
            if (!showing) sendNavigationState(NAVIGATION_ENDED)
            return
        }
        if (firstUpdate) {
            log(
                "HUD guidance broadcast started icon=${info.icon} " +
                    "nextMeters=${info.nextDistanceMeters} " +
                    "remainingMeters=${info.destinationDistanceMeters}",
            )
        } else if (previousIcon != info.icon) {
            log("HUD maneuver broadcast changed icon=${info.icon}")
        }
        showing = true
        lastSent = info
    }

    @Synchronized
    override fun showArrival() {
        if (arrivalShowing) return
        val needsStart = !showing
        if (needsStart && !sendNavigationState(NAVIGATION_STARTED)) {
            return
        }
        if (!sendNavigationState(NAVIGATION_ARRIVED)) {
            if (needsStart) sendNavigationState(NAVIGATION_ENDED)
            return
        }
        showing = true
        arrivalShowing = true
        lastSent = null
        log("HUD destination indication started")
    }

    @Synchronized
    override fun clear() {
        if (!showing) {
            showing = false
            arrivalShowing = false
            lastSent = null
            return
        }
        val stopped = sendNavigationState(NAVIGATION_ENDED)
        showing = false
        arrivalShowing = false
        lastSent = null
        if (stopped) log("HUD guidance broadcast cleared")
    }

    private fun clearArrivalForNewRoute(): Boolean {
        if (!sendNavigationState(NAVIGATION_ENDED)) {
            return false
        }
        showing = false
        arrivalShowing = false
        lastSent = null
        return true
    }

    private fun sendNavigationState(state: Int): Boolean =
        sendHudBroadcast(
            point = "broadcast-state",
            intent = newHudIntent()
                .putExtra(EXTRA_KEY_TYPE, NAVIGATION_STATE_KEY_TYPE)
                .putExtra(EXTRA_STATE, state),
        )

    private fun sendNavigationInfo(info: AmapNavigationInfo): Boolean =
        sendHudBroadcast(
            point = "broadcast-guidance",
            intent = newHudIntent()
                .putExtra(EXTRA_KEY_TYPE, GUIDANCE_KEY_TYPE)
                // Route guidance inputs do not include vehicle heading.
                .putExtra(EXTRA_CAR_DIRECTION, -1)
                .putExtra(EXTRA_ICON, info.icon)
                .putExtra(EXTRA_SEG_REMAIN_DISTANCE, info.nextDistanceMeters.asHudInt())
                .putExtra(EXTRA_SEG_REMAIN_TIME, -1)
                .putExtra(EXTRA_ROAD_TYPE, -1)
                .putExtra(EXTRA_LIMITED_SPEED, -1)
                .putExtra(EXTRA_CAMERA_DISTANCE, -1)
                .putExtra(EXTRA_ROUTE_ALL_DISTANCE, -1)
                .putExtra(EXTRA_CAMERA_TYPE, -1)
                .putExtra(EXTRA_NEXT_ROAD_NAME, info.nextRoad)
                .putExtra(EXTRA_SAPA_DISTANCE, -1)
                .putExtra(EXTRA_SAPA_TYPE, -1)
                .putExtra(
                    EXTRA_ROUTE_REMAIN_DISTANCE,
                    info.destinationDistanceMeters.asHudOptionalInt(),
                )
                .putExtra(EXTRA_ROUTE_REMAIN_TIME, info.etaSeconds.asHudOptionalInt())
                .putExtra(EXTRA_ROUNDABOUT_NUMBER, info.roundaboutExit)
                .putExtra(EXTRA_SAPA_NAME, ""),
        )

    private fun sendHudBroadcast(
        point: String,
        intent: Intent,
    ): Boolean {
        return try {
            appContext.sendBroadcast(intent)
            true
        } catch (error: Throwable) {
            log("HUD $point failed=${error.javaClass.simpleName}")
            false
        }
    }

    private fun newHudIntent(): Intent =
        Intent(AUTONAVI_STANDARD_BROADCAST_SEND)

    private fun Long.asHudInt(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    private fun Long.asHudOptionalInt(): Int =
        if (this < 0) -1 else coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private companion object {
        const val AUTONAVI_STANDARD_BROADCAST_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND"
        const val EXTRA_KEY_TYPE = "KEY_TYPE"
        const val EXTRA_STATE = "EXTRA_STATE"
        const val EXTRA_CAR_DIRECTION = "CAR_DIRECTION"
        const val EXTRA_ICON = "ICON"
        const val EXTRA_SEG_REMAIN_DISTANCE = "SEG_REMAIN_DIS"
        const val EXTRA_SEG_REMAIN_TIME = "SEG_REMAIN_TIME"
        const val EXTRA_ROAD_TYPE = "ROAD_TYPE"
        const val EXTRA_LIMITED_SPEED = "LIMITED_SPEED"
        const val EXTRA_CAMERA_DISTANCE = "CAMERA_DIST"
        const val EXTRA_ROUTE_ALL_DISTANCE = "ROUTE_ALL_DIS"
        const val EXTRA_CAMERA_TYPE = "CAMERA_TYPE"
        const val EXTRA_NEXT_ROAD_NAME = "NEXT_ROAD_NAME"
        const val EXTRA_SAPA_DISTANCE = "SAPA_DIST"
        const val EXTRA_SAPA_TYPE = "SAPA_TYPE"
        const val EXTRA_ROUTE_REMAIN_DISTANCE = "ROUTE_REMAIN_DIS"
        const val EXTRA_ROUTE_REMAIN_TIME = "ROUTE_REMAIN_TIME"
        const val EXTRA_ROUNDABOUT_NUMBER = "ROUNG_ABOUT_NUM"
        const val EXTRA_SAPA_NAME = "SAPA_NAME"
        const val GUIDANCE_KEY_TYPE = 10001
        const val NAVIGATION_STATE_KEY_TYPE = 10019
        const val NAVIGATION_STARTED = 8
        const val NAVIGATION_ARRIVED = 39
        const val NAVIGATION_ENDED = 9
    }
}

/** Parses CarPlay route guidance and forwards normalized updates to the AMap HUD output. */
internal class AmapHudBroadcastBridge(
    context: Context,
    private val log: (String) -> Unit,
) : Closeable {
    private val route = RouteGuidanceState()
    private val output: AmapHudOutput = AmapHudBroadcastOutput(context, log)
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "geekplay-amap-hud").apply { isDaemon = true }
    }

    fun start() {
        if (!started.compareAndSet(false, true) || closed.get()) return
        try {
            worker.scheduleWithFixedDelay(
                { runSafely("stale check") { tick() } },
                STALE_CHECK_MILLIS,
                STALE_CHECK_MILLIS,
                TimeUnit.MILLISECONDS,
            )
        } catch (_: RejectedExecutionException) {
            // Teardown won the race.
        }
    }

    fun onFrame(frame: Iap2Frame) {
        if (frame.messageId != RouteGuidanceState.ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != RouteGuidanceState.ROUTE_GUIDANCE_MANEUVER_UPDATE
        ) {
            return
        }
        dispatch("route frame") {
            val change = route.accept(frame.messageId, frame.payload)
            when (change) {
                RouteGuidanceChange.GUIDANCE -> publishCurrent()
                RouteGuidanceChange.ARRIVED -> output.showArrival()
                RouteGuidanceChange.CLEAR -> output.clear()
                RouteGuidanceChange.NONE -> Unit
            }
        }
    }

    fun clear() {
        dispatch("clear") {
            route.clear()
            output.clear()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            worker.execute {
                runSafely("close") {
                    route.clear()
                    output.clear()
                }
            }
        } catch (_: RejectedExecutionException) {
            // Already shutting down.
        } finally {
            worker.shutdown()
        }
    }

    private fun tick() {
        if (route.arrivalActive()) {
            output.showArrival()
            return
        }
        if (route.current() == null) {
            output.clear()
        } else {
            publishCurrent()
        }
    }

    private fun publishCurrent() {
        val guidance = route.current() ?: run {
            output.clear()
            return
        }
        output.showGuidance(AmapNavigationInfo.active(guidance))
    }

    private fun dispatch(operation: String, block: () -> Unit) {
        if (closed.get()) return
        try {
            worker.execute { runSafely(operation, block) }
        } catch (_: RejectedExecutionException) {
            // Teardown won the race.
        }
    }

    private inline fun runSafely(operation: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            logFailure("HUD $operation", error)
        }
    }

    private fun logFailure(operation: String, error: Throwable) {
        log("$operation failed=${error.javaClass.simpleName}")
    }

    companion object {
        private const val STALE_CHECK_MILLIS = 1_000L
    }
}
