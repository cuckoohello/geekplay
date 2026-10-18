package com.geekplay.vehicle.navigation

enum class NavigationManeuver {
    CURRENT_POSITION,
    STRAIGHT,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    U_TURN_LEFT,
    U_TURN_RIGHT,
    KEEP_DIRECTION,
    WAYPOINT,
    DESTINATION,
    ENTER_ROUNDABOUT,
    ENTER_LEFT_ROUNDABOUT,
    EXIT_ROUNDABOUT,
    EXIT_LEFT_ROUNDABOUT,
}

data class NavigationGuidance(
    val maneuver: NavigationManeuver,
    val roundaboutExit: Int = 0,
    val nextRoad: String = "",
    val distanceToNextManeuverMeters: Long = 0,
    val remainingDistanceMeters: Long = 0,
    val remainingTimeSeconds: Long = 0,
) {
    init {
        require(roundaboutExit >= 0)
        require(distanceToNextManeuverMeters >= 0)
        require(remainingDistanceMeters >= 0)
        require(remainingTimeSeconds >= 0)
    }
}

/**
 * Vehicle-owned navigation presentation boundary.
 *
 * Implementations must be idempotent because phone protocols can repeat equivalent updates.
 * [clear] is also the mandatory session-teardown operation.
 */
interface NavigationGuidanceSink {
    fun showGuidance(guidance: NavigationGuidance)
    fun showArrival()
    fun clear()
}

object NoOpNavigationGuidanceSink : NavigationGuidanceSink {
    override fun showGuidance(guidance: NavigationGuidance) = Unit
    override fun showArrival() = Unit
    override fun clear() = Unit
}
