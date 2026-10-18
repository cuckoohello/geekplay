package com.geekplay.platform.android.navigation

import android.content.Context
import android.content.Intent
import android.util.Log
import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver

/**
 * AMap Auto standard-broadcast adapter for structured navigation guidance.
 *
 * This class contains no head-unit identity checks or vendor APIs: its boundary is the public
 * Android broadcast mechanism and the AMap Auto `AUTONAVI_STANDARD_BROADCAST_SEND` vocabulary.
 */
class AmapStandardBroadcastNavigationGuidanceSink(
    context: Context,
) : NavigationGuidanceSink {
    private val appContext = context.applicationContext
    private var showing = false
    private var arrivalShowing = false
    private var lastGuidance: NavigationGuidance? = null

    @Synchronized
    override fun showGuidance(guidance: NavigationGuidance) {
        if (guidance == lastGuidance) return
        if (arrivalShowing && !endNavigation()) return
        if (!showing && !sendState(NAVIGATION_STARTED)) return
        if (!sendGuidance(guidance)) {
            if (!showing) sendState(NAVIGATION_ENDED)
            return
        }
        showing = true
        arrivalShowing = false
        lastGuidance = guidance
    }

    @Synchronized
    override fun showArrival() {
        if (arrivalShowing) return
        val startedHere = !showing
        if (startedHere && !sendState(NAVIGATION_STARTED)) return
        if (!sendState(NAVIGATION_ARRIVED)) {
            if (startedHere) sendState(NAVIGATION_ENDED)
            return
        }
        showing = true
        arrivalShowing = true
        lastGuidance = null
    }

    @Synchronized
    override fun clear() {
        if (showing) sendState(NAVIGATION_ENDED)
        reset()
    }

    private fun endNavigation(): Boolean {
        if (!sendState(NAVIGATION_ENDED)) return false
        reset()
        return true
    }

    private fun reset() {
        showing = false
        arrivalShowing = false
        lastGuidance = null
    }

    private fun sendState(state: Int): Boolean =
        send(
            Intent(ACTION_AMAP_NAVIGATION)
                .putExtra(KEY_TYPE, NAVIGATION_STATE_KEY_TYPE)
                .putExtra(EXTRA_STATE, state),
        )

    private fun sendGuidance(guidance: NavigationGuidance): Boolean =
        send(
            Intent(ACTION_AMAP_NAVIGATION)
                .putExtra(KEY_TYPE, GUIDANCE_KEY_TYPE)
                .putExtra("CAR_DIRECTION", -1)
                .putExtra("ICON", AmapManeuverIconMapper.icon(guidance.maneuver))
                .putExtra("SEG_REMAIN_DIS", guidance.distanceToNextManeuverMeters.hudInt())
                .putExtra("SEG_REMAIN_TIME", -1)
                .putExtra("ROAD_TYPE", -1)
                .putExtra("LIMITED_SPEED", -1)
                .putExtra("CAMERA_DIST", -1)
                .putExtra("ROUTE_ALL_DIS", -1)
                .putExtra("CAMERA_TYPE", -1)
                .putExtra("NEXT_ROAD_NAME", guidance.nextRoad)
                .putExtra("SAPA_DIST", -1)
                .putExtra("SAPA_TYPE", -1)
                .putExtra("ROUTE_REMAIN_DIS", guidance.remainingDistanceMeters.hudInt())
                .putExtra("ROUTE_REMAIN_TIME", guidance.remainingTimeSeconds.hudInt())
                .putExtra("ROUNG_ABOUT_NUM", guidance.roundaboutExit)
                .putExtra("SAPA_NAME", ""),
        )

    private fun send(intent: Intent): Boolean = try {
        appContext.sendBroadcast(intent)
        true
    } catch (error: Throwable) {
        Log.w(TAG, "AMap navigation broadcast failed=${error.javaClass.simpleName}")
        false
    }

    private fun Long.hudInt(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    private companion object {
        const val TAG = "AmapNavigation"
        const val ACTION_AMAP_NAVIGATION = "AUTONAVI_STANDARD_BROADCAST_SEND"
        const val KEY_TYPE = "KEY_TYPE"
        const val EXTRA_STATE = "EXTRA_STATE"
        const val GUIDANCE_KEY_TYPE = 10001
        const val NAVIGATION_STATE_KEY_TYPE = 10019
        const val NAVIGATION_STARTED = 8
        const val NAVIGATION_ARRIVED = 39
        const val NAVIGATION_ENDED = 9
    }
}

internal object AmapManeuverIconMapper {
    fun icon(maneuver: NavigationManeuver): Int =
        when (maneuver) {
            NavigationManeuver.CURRENT_POSITION -> VEHICLE_SELF
            NavigationManeuver.STRAIGHT -> FORWARD
            NavigationManeuver.TURN_LEFT -> LEFT
            NavigationManeuver.TURN_RIGHT -> RIGHT
            NavigationManeuver.SLIGHT_LEFT -> LEFT_FRONT
            NavigationManeuver.SLIGHT_RIGHT -> RIGHT_FRONT
            NavigationManeuver.SHARP_LEFT -> LEFT_REAR
            NavigationManeuver.SHARP_RIGHT -> RIGHT_REAR
            NavigationManeuver.U_TURN_LEFT -> LEFT_UTURN
            NavigationManeuver.U_TURN_RIGHT -> RIGHT_UTURN
            NavigationManeuver.KEEP_DIRECTION -> KEEP_DIRECTION
            NavigationManeuver.WAYPOINT -> WAYPOINT
            NavigationManeuver.DESTINATION -> DESTINATION
            NavigationManeuver.ENTER_ROUNDABOUT -> ENTER_ROUNDABOUT
            NavigationManeuver.ENTER_LEFT_ROUNDABOUT -> ENTER_LEFT_ROUNDABOUT
            NavigationManeuver.EXIT_ROUNDABOUT -> EXIT_ROUNDABOUT
            NavigationManeuver.EXIT_LEFT_ROUNDABOUT -> EXIT_LEFT_ROUNDABOUT
        }

    private const val VEHICLE_SELF = 1
    private const val LEFT = 2
    private const val RIGHT = 3
    private const val LEFT_FRONT = 4
    private const val RIGHT_FRONT = 5
    private const val LEFT_REAR = 6
    private const val RIGHT_REAR = 7
    private const val LEFT_UTURN = 8
    private const val FORWARD = 9
    private const val WAYPOINT = 10
    private const val ENTER_ROUNDABOUT = 11
    private const val EXIT_ROUNDABOUT = 12
    private const val DESTINATION = 15
    private const val ENTER_LEFT_ROUNDABOUT = 17
    private const val EXIT_LEFT_ROUNDABOUT = 18
    private const val RIGHT_UTURN = 19
    private const val KEEP_DIRECTION = 20
}
