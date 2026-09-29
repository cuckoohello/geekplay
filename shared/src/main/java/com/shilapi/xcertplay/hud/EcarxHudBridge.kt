package com.shilapi.xcertplay.hud

import android.content.Context
import android.content.Intent
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class AmapNavigationInfo(
    val icon: Int,
    val roundaboutExit: Int,
    val nextRoad: String,
    val nextDistanceMeters: Long,
    val destinationDistanceMeters: Long,
    val etaSeconds: Long,
) {
    companion object {
        fun active(guidance: RouteGuidance): AmapNavigationInfo = AmapNavigationInfo(
            icon = AmapManeuverIcons.icon(guidance.maneuverType, guidance.drivingSide),
            roundaboutExit = AmapManeuverIcons.roundaboutExit(guidance.maneuverType),
            nextRoad = guidance.road,
            nextDistanceMeters = guidance.distanceToNextManeuverMeters.toLong(),
            destinationDistanceMeters = guidance.remainingMeters ?: 0,
            etaSeconds = guidance.remainingSeconds ?: 0,
        )
    }
}

/** Apple maneuver values mapped to the AMap broadcast icon vocabulary used by E01. */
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
            5, 8, 9, 15, 16, 17, 51 -> ICON_KEEP_DIRECTION // No exact E01 icon
            6, 19 -> if (leftHandTraffic) ICON_ENTER_LEFT_ROUNDABOUT else ICON_ENTER_ROUNDABOUT
            7 -> if (leftHandTraffic) ICON_EXIT_LEFT_ROUNDABOUT else ICON_EXIT_ROUNDABOUT
            10, 12, 24, 25, 27 -> ICON_DESTINATION // State 39 requires separate lifecycle handling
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

/**
 * Sends CarPlay route guidance through E01's exported AMap-compatible Extraservice receiver.
 *
 * No vendor SDK is linked: the receiver is resolved before each output lifecycle and all
 * broadcasts are explicit, so unrelated AMap-compatible apps cannot consume navigation state.
 */
internal class EcarxHudBridge(
    context: Context,
    private val log: (String) -> Unit,
) : Closeable {
    private val appContext = context.applicationContext
    private val route = RouteGuidanceState()
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "geekplay-ecarx-hud").apply { isDaemon = true }
    }

    private var receiverAvailable = false
    private var showing = false
    private var arrivalShowing = false
    private var lastSent: AmapNavigationInfo? = null
    private var unavailableLogged = false

    fun start() {
        if (!started.compareAndSet(false, true) || closed.get()) return
        dispatch("start") { resolveReceiverIfAvailable() }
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
                RouteGuidanceChange.ARRIVED -> publishArrival()
                RouteGuidanceChange.CLEAR -> clearOutput()
                RouteGuidanceChange.NONE -> Unit
            }
        }
    }

    fun clear() {
        dispatch("clear") {
            route.clear()
            clearOutput()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            worker.execute {
                runSafely("close") {
                    route.clear()
                    clearOutput()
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
            if (!arrivalShowing) publishArrival()
            return
        }
        if (!receiverAvailable && !resolveReceiverIfAvailable()) return
        if (route.current() == null) {
            clearOutput()
        } else {
            publishCurrent()
        }
    }

    private fun publishCurrent() {
        if (!receiverAvailable && !resolveReceiverIfAvailable()) return
        val guidance = route.current() ?: run {
            clearOutput()
            return
        }
        val info = AmapNavigationInfo.active(guidance)
        if (info == lastSent) return
        if (arrivalShowing && !clearArrivalForNewRoute()) return
        val firstUpdate = !showing
        val previousIcon = lastSent?.icon

        if (!showing && !sendNavigationState(NAVIGATION_STARTED)) {
            receiverAvailable = false
            return
        }
        if (!sendNavigationInfo(info)) {
            if (!showing) sendNavigationState(NAVIGATION_ENDED)
            receiverAvailable = false
            return
        }
        if (firstUpdate) {
            log(
                "HUD guidance broadcast started icon=${info.icon} " +
                    "nextMeters=${info.nextDistanceMeters} remainingMeters=${info.destinationDistanceMeters}",
            )
        } else if (previousIcon != info.icon) {
            log("HUD maneuver broadcast changed icon=${info.icon}")
        }
        showing = true
        lastSent = info
    }

    private fun publishArrival() {
        if (arrivalShowing) return
        if (!receiverAvailable && !resolveReceiverIfAvailable()) return
        val needsStart = !showing
        if (needsStart && !sendNavigationState(NAVIGATION_STARTED)) {
            receiverAvailable = false
            return
        }
        if (!sendNavigationState(NAVIGATION_ARRIVED)) {
            if (needsStart) sendNavigationState(NAVIGATION_ENDED)
            receiverAvailable = false
            return
        }
        showing = true
        arrivalShowing = true
        lastSent = null
        log("HUD destination indication started")
    }

    private fun clearArrivalForNewRoute(): Boolean {
        if (!sendNavigationState(NAVIGATION_ENDED)) {
            receiverAvailable = false
            return false
        }
        showing = false
        arrivalShowing = false
        lastSent = null
        return true
    }

    private fun clearOutput() {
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

    private fun resolveReceiverIfAvailable(): Boolean {
        if (closed.get()) return false
        val receiverInfo = try {
            appContext.packageManager
                .queryBroadcastReceivers(newHudIntent(), 0)
                .firstOrNull()
                ?.activityInfo
        } catch (error: Throwable) {
            logFailure("HUD broadcast receiver resolution", error)
            null
        }
        val resolved = receiverInfo?.packageName == EXTRASERVICE_PACKAGE &&
            receiverInfo.name == EXTRASERVICE_RECEIVER
        receiverAvailable = resolved
        if (!resolved) {
            if (!unavailableLogged) {
                unavailableLogged = true
                log("HUD broadcast receiver unavailable; CarPlay continues without HUD output")
            }
            return false
        }
        unavailableLogged = false
        log("HUD broadcast receiver available component=$EXTRASERVICE_PACKAGE/$EXTRASERVICE_RECEIVER")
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
                // RouteGuidance does not include vehicle heading; -1 preserves the E01 default.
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
                .putExtra(EXTRA_ROUTE_REMAIN_DISTANCE, info.destinationDistanceMeters.asHudInt())
                .putExtra(EXTRA_ROUTE_REMAIN_TIME, info.etaSeconds.asHudInt())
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
            logFailure("HUD $point", error)
            false
        }
    }

    private fun newHudIntent(): Intent =
        Intent(AUTONAVI_STANDARD_BROADCAST_SEND)
            .setClassName(EXTRASERVICE_PACKAGE, EXTRASERVICE_RECEIVER)

    private fun Long.asHudInt(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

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
        private const val AUTONAVI_STANDARD_BROADCAST_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND"
        private const val EXTRASERVICE_PACKAGE = "com.neusoft.extraservice"
        private const val EXTRASERVICE_RECEIVER =
            "com.neusoft.extraservice.receiver.AutoNaviReceiver"
        private const val EXTRA_KEY_TYPE = "KEY_TYPE"
        private const val EXTRA_STATE = "EXTRA_STATE"
        private const val EXTRA_CAR_DIRECTION = "CAR_DIRECTION"
        private const val EXTRA_ICON = "ICON"
        private const val EXTRA_SEG_REMAIN_DISTANCE = "SEG_REMAIN_DIS"
        private const val EXTRA_SEG_REMAIN_TIME = "SEG_REMAIN_TIME"
        private const val EXTRA_ROAD_TYPE = "ROAD_TYPE"
        private const val EXTRA_LIMITED_SPEED = "LIMITED_SPEED"
        private const val EXTRA_CAMERA_DISTANCE = "CAMERA_DIST"
        private const val EXTRA_ROUTE_ALL_DISTANCE = "ROUTE_ALL_DIS"
        private const val EXTRA_CAMERA_TYPE = "CAMERA_TYPE"
        private const val EXTRA_NEXT_ROAD_NAME = "NEXT_ROAD_NAME"
        private const val EXTRA_SAPA_DISTANCE = "SAPA_DIST"
        private const val EXTRA_SAPA_TYPE = "SAPA_TYPE"
        private const val EXTRA_ROUTE_REMAIN_DISTANCE = "ROUTE_REMAIN_DIS"
        private const val EXTRA_ROUTE_REMAIN_TIME = "ROUTE_REMAIN_TIME"
        private const val EXTRA_ROUNDABOUT_NUMBER = "ROUNG_ABOUT_NUM"
        private const val EXTRA_SAPA_NAME = "SAPA_NAME"
        private const val GUIDANCE_KEY_TYPE = 10001
        private const val NAVIGATION_STATE_KEY_TYPE = 10019
        private const val NAVIGATION_STARTED = 8
        private const val NAVIGATION_ARRIVED = 39
        private const val NAVIGATION_ENDED = 9
        private const val STALE_CHECK_MILLIS = 1_000L
    }
}
