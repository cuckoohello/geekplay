package com.geekplay.protocol.carlife

import com.geekplay.vehicle.navigation.NavigationGuidance
import com.geekplay.vehicle.navigation.NavigationGuidanceSink
import com.geekplay.vehicle.navigation.NavigationManeuver
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal class CarLifeNavigationGuidanceController(
    private val sender: CarLifeFrameSender,
    private val sink: NavigationGuidanceSink,
    private val nanoTime: () -> Long = System::nanoTime,
) : Closeable {
    private enum class State { NEW, WAITING_FOR_SUPPORT, ACTIVE, UNAVAILABLE, CLOSED }

    private val lock = Any()
    private val staleWorker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "carlife-navigation-stale").apply { isDaemon = true }
    }
    private var state = State.NEW
    private var lastGuidanceNanos: Long? = null
    private var staleFuture: ScheduledFuture<*>? = null

    fun onEstablished() = synchronized(lock) {
        if (state != State.NEW) return
        state = if (sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE)) {
            State.WAITING_FOR_SUPPORT
        } else {
            State.UNAVAILABLE
        }
    }

    fun accept(frame: CarLifeFrame) {
        if (frame.channel != CarLifeChannel.COMMAND) return
        synchronized(lock) {
            if (state == State.CLOSED) return
            runCatching {
                when (frame.serviceType) {
                    CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE ->
                        acceptSubscription(frame.payload)
                    CarLifeService.MODULE_STATUS ->
                        acceptModuleStatus(frame.payload)
                    CarLifeService.NAVI_NEXT_TURN_INFO ->
                        acceptNavigation(frame.payload)
                }
            }
        }
    }

    private fun acceptSubscription(payload: ByteArray) {
        if (state != State.WAITING_FOR_SUPPORT) return
        val supported = CarLifeProtoCodec.decodeSubscriptionList(payload).modules.any {
            it.moduleId == TURN_BY_TURN_MODULE_ID && it.supported == true
        }
        state = when {
            !supported -> State.UNAVAILABLE
            sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE_START) -> State.ACTIVE
            else -> State.UNAVAILABLE
        }
    }

    private fun acceptModuleStatus(payload: ByteArray) {
        val status = CarLifeProtoCodec.decodeModuleStatusList(payload).statuses
            .lastOrNull { it.moduleId == NAVIGATION_MODULE_ID }
            ?: return
        if (status.statusId == NAVIGATION_STATUS_IDLE || status.statusId == NAVIGATION_STATUS_STOP) {
            clearGuidance()
        }
    }

    private fun acceptNavigation(payload: ByteArray) {
        if (state != State.ACTIVE) return
        val navigation = CarLifeProtoCodec.decodeNavigationInfo(payload)
        when (navigation.action) {
            ACTION_SHOW, ACTION_UPDATE -> {
                sink.showGuidance(
                    NavigationGuidance(
                        maneuver = carLifeManeuver(navigation.nextTurn),
                        nextRoad = navigation.roadName,
                        distanceToNextManeuverMeters =
                            navigation.remainDistanceMeters.coerceAtLeast(0).toLong(),
                        remainingDistanceMeters =
                            navigation.totalDistanceMeters.coerceAtLeast(0).toLong(),
                        remainingTimeSeconds =
                            navigation.remainingTimeSeconds.coerceAtLeast(0).toLong(),
                    ),
                )
                lastGuidanceNanos = nanoTime()
                scheduleStaleClear()
            }
            ACTION_HIDE -> clearGuidance()
        }
    }

    private fun scheduleStaleClear() {
        staleFuture?.cancel(false)
        val expected = lastGuidanceNanos ?: return
        staleFuture = staleWorker.schedule(
            {
                synchronized(lock) {
                    if (
                        state == State.ACTIVE &&
                        lastGuidanceNanos == expected &&
                        nanoTime() - expected >= STALE_GUIDANCE_NANOS
                    ) {
                        clearGuidance()
                    }
                }
            },
            STALE_GUIDANCE_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun clearGuidance() {
        staleFuture?.cancel(false)
        staleFuture = null
        lastGuidanceNanos = null
        sink.clear()
    }

    private fun sendSubscription(serviceType: Int): Boolean =
        sender.send(
            CarLifeFrame(
                channel = CarLifeChannel.COMMAND,
                serviceType = serviceType,
                payload = SUBSCRIPTION_PAYLOAD,
            ),
        )

    private fun carLifeManeuver(code: Int): NavigationManeuver =
        when (code) {
            1, 17, 22, 37, 40, 43, 48 -> NavigationManeuver.STRAIGHT
            2, 16, 21, 38, 41, 44, 49, in 62..63 ->
                NavigationManeuver.SLIGHT_RIGHT
            3, 12, 15, 19, 33, 35, 46, in 55..59 ->
                NavigationManeuver.TURN_RIGHT
            4 -> NavigationManeuver.SHARP_RIGHT
            5, in 64..68 -> NavigationManeuver.U_TURN_LEFT
            6 -> NavigationManeuver.SHARP_LEFT
            7, 11, 13, 18, 32, 34, 45, in 50..54 ->
                NavigationManeuver.TURN_LEFT
            8, 14, 20, 36, 39, 42, 47, in 60..61 ->
                NavigationManeuver.SLIGHT_LEFT
            9, in 69..76 -> NavigationManeuver.ENTER_ROUNDABOUT
            10 -> NavigationManeuver.EXIT_ROUNDABOUT
            24 -> NavigationManeuver.DESTINATION
            in 25..28 -> NavigationManeuver.WAYPOINT
            in 29..31 -> NavigationManeuver.KEEP_DIRECTION
            else -> NavigationManeuver.CURRENT_POSITION
        }

    override fun close() {
        synchronized(lock) {
            if (state == State.CLOSED) return
            if (state == State.ACTIVE) {
                runCatching { sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP) }
            }
            state = State.CLOSED
            clearGuidance()
            staleWorker.shutdownNow()
        }
    }

    private companion object {
        const val TURN_BY_TURN_MODULE_ID = 0
        const val NAVIGATION_MODULE_ID = 2
        const val NAVIGATION_STATUS_IDLE = 0
        const val NAVIGATION_STATUS_STOP = 2
        const val ACTION_SHOW = 1
        const val ACTION_UPDATE = 2
        const val ACTION_HIDE = 3
        const val STALE_GUIDANCE_MILLIS = 30_000L
        const val STALE_GUIDANCE_NANOS = STALE_GUIDANCE_MILLIS * 1_000_000L
        val SUBSCRIPTION_PAYLOAD = CarLifeProtoCodec.encode(
            CarLifeSubscriptionList(
                listOf(CarLifeSubscriptionModule(moduleId = TURN_BY_TURN_MODULE_ID)),
            ),
        )
    }
}
