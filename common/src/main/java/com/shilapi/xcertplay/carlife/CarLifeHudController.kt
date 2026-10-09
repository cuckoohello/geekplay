package com.shilapi.xcertplay.carlife

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.hud.AmapHudBroadcastOutput
import com.shilapi.xcertplay.hud.AmapHudOutput
import com.shilapi.xcertplay.hud.AmapNavigationInfo
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal interface CarLifeHud : Closeable {
    fun onEstablished()
    fun accept(frame: CarLifeFrame)
}

internal fun interface CarLifeHudFactory {
    fun create(context: Context, sender: CarLifeFrameSender): CarLifeHud
}

internal object AndroidCarLifeHudFactory : CarLifeHudFactory {
    override fun create(context: Context, sender: CarLifeFrameSender): CarLifeHud {
        val appContext = context.applicationContext
        if (!AirPlayPersistence.loadHudEnabled(appContext)) return NoOpCarLifeHud
        return CarLifeHudController(
            sender = sender,
            output = AmapHudBroadcastOutput(appContext) { message ->
                Log.i(TAG, message)
            },
            log = { message -> Log.i(TAG, message) },
        )
    }

    private const val TAG = "CarLifeHud"
}

internal object NoOpCarLifeHud : CarLifeHud {
    override fun onEstablished() = Unit
    override fun accept(frame: CarLifeFrame) = Unit
    override fun close() = Unit
}

internal object CarLifeAmapManeuverIcons {
    fun icon(nextTurn: Int): Int =
        when (nextTurn) {
            1 -> 9
            2 -> 5
            3 -> 3
            4 -> 7
            5 -> 8
            6 -> 6
            7 -> 2
            8 -> 4
            9 -> 11
            10 -> 12
            23 -> 1
            24 -> 15
            in 11..22,
            in 25..76 -> 20
            else -> 1
        }
}

internal class CarLifeHudController(
    private val sender: CarLifeFrameSender,
    private val output: AmapHudOutput,
    private val log: (String) -> Unit = {},
    private val nanoTime: () -> Long = System::nanoTime,
) : CarLifeHud {
    private enum class SubscriptionState {
        NEW,
        WAITING_FOR_SUPPORT,
        ACTIVE,
        UNAVAILABLE,
        CLOSED,
    }

    private val lock = Any()
    private var state = SubscriptionState.NEW
    private var lastGuidanceNs: Long? = null
    private var staleWorker: ScheduledExecutorService? = null
    private var staleFuture: ScheduledFuture<*>? = null

    override fun onEstablished() {
        synchronized(lock) {
            if (state != SubscriptionState.NEW) return
            if (sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE)) {
                state = SubscriptionState.WAITING_FOR_SUPPORT
                log("CarLife HUD module support requested")
            } else {
                state = SubscriptionState.UNAVAILABLE
                log("CarLife HUD module support request failed")
            }
        }
    }

    override fun accept(frame: CarLifeFrame) {
        if (frame.channel != CarLifeChannel.COMMAND) return
        if (
            frame.serviceType != CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE &&
            frame.serviceType != CarLifeService.MODULE_STATUS &&
            frame.serviceType != CarLifeService.NAVI_NEXT_TURN_INFO
        ) {
            return
        }
        try {
            synchronized(lock) {
                if (state == SubscriptionState.CLOSED) return
                when (frame.serviceType) {
                    CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE ->
                        acceptSubscription(frame.payload)
                    CarLifeService.MODULE_STATUS ->
                        acceptModuleStatus(frame.payload)
                    CarLifeService.NAVI_NEXT_TURN_INFO ->
                        acceptNavigation(frame.payload)
                }
            }
        } catch (error: Throwable) {
            log(
                "CarLife HUD service=${frame.serviceType} ignored=" +
                    error.javaClass.simpleName,
            )
        }
    }

    internal fun checkStale() {
        synchronized(lock) {
            if (state != SubscriptionState.ACTIVE) return
            val updated = lastGuidanceNs ?: return
            if (nanoTime() - updated < STALE_GUIDANCE_NS) return
            lastGuidanceNs = null
            cancelStaleCheckLocked(releaseWorker = true)
            output.clear()
            log("CarLife HUD guidance cleared after timeout")
        }
    }

    internal fun hasScheduledStaleCheck(): Boolean =
        synchronized(lock) { staleFuture != null }

    override fun close() {
        synchronized(lock) {
            if (state == SubscriptionState.CLOSED) return
            if (state == SubscriptionState.ACTIVE) {
                if (!sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP)) {
                    log("CarLife HUD subscription stop failed")
                }
            }
            state = SubscriptionState.CLOSED
            lastGuidanceNs = null
            cancelStaleCheckLocked(releaseWorker = true)
            runCatching { output.clear() }
                .onFailure { error ->
                    log("CarLife HUD clear failed=${error.javaClass.simpleName}")
                }
        }
    }

    private fun acceptSubscription(payload: ByteArray) {
        if (state != SubscriptionState.WAITING_FOR_SUPPORT) return
        val subscription = CarLifeProtoCodec.decodeSubscriptionList(payload)
        val supported = subscription.modules.any { module ->
            module.moduleId == TURN_BY_TURN_MODULE_ID && module.supported == true
        }
        if (!supported) {
            state = SubscriptionState.UNAVAILABLE
            log("CarLife HUD turn-by-turn module unsupported")
            return
        }
        if (sendSubscription(CarLifeService.CARLIFE_DATA_SUBSCRIBE_START)) {
            state = SubscriptionState.ACTIVE
            log("CarLife HUD turn-by-turn subscription started")
        } else {
            state = SubscriptionState.UNAVAILABLE
            log("CarLife HUD turn-by-turn subscription start failed")
        }
    }

    private fun acceptModuleStatus(payload: ByteArray) {
        val status = CarLifeProtoCodec.decodeModuleStatusList(payload)
            .statuses
            .lastOrNull { it.moduleId == NAVIGATION_MODULE_ID }
            ?: return
        when (status.statusId) {
            NAVIGATION_STATUS_START ->
                log("CarLife HUD navigation module started")
            NAVIGATION_STATUS_IDLE,
            NAVIGATION_STATUS_STOP -> {
                lastGuidanceNs = null
                cancelStaleCheckLocked(releaseWorker = true)
                output.clear()
                log("CarLife HUD navigation module stopped status=${status.statusId}")
            }
        }
    }

    private fun acceptNavigation(payload: ByteArray) {
        if (state != SubscriptionState.ACTIVE) return
        val navigation = CarLifeProtoCodec.decodeNavigationInfo(payload)
        when (navigation.action) {
            ACTION_SHOW,
            ACTION_UPDATE -> {
                val info = AmapNavigationInfo(
                    icon = CarLifeAmapManeuverIcons.icon(navigation.nextTurn),
                    roundaboutExit = 0,
                    nextRoad = navigation.roadName,
                    nextDistanceMeters = navigation.remainDistanceMeters.toLong(),
                    destinationDistanceMeters = navigation.totalDistanceMeters.toLong(),
                    etaSeconds = navigation.remainingTimeSeconds.toLong(),
                )
                output.showGuidance(info)
                val updatedNs = nanoTime()
                lastGuidanceNs = updatedNs
                scheduleStaleCheckLocked(updatedNs)
                log(
                    "CarLife HUD guidance action=${navigation.action} " +
                        "icon=${info.icon} nextMeters=${info.nextDistanceMeters}",
                )
            }
            ACTION_HIDE -> {
                lastGuidanceNs = null
                cancelStaleCheckLocked(releaseWorker = true)
                output.clear()
                log("CarLife HUD guidance hidden")
            }
        }
    }

    private fun sendSubscription(serviceType: Int): Boolean =
        runCatching {
            sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.COMMAND,
                    serviceType = serviceType,
                    payload = SUBSCRIPTION_PAYLOAD,
                ),
            )
        }.onFailure { error ->
            log(
                "CarLife HUD send service=$serviceType failed=" +
                    error.javaClass.simpleName,
            )
        }.getOrDefault(false)

    private fun scheduleStaleCheckLocked(updatedNs: Long) {
        cancelStaleCheckLocked()
        val worker = staleWorker ?: Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "carlife-hud-stale").apply { isDaemon = true }
        }.also { staleWorker = it }
        try {
            staleFuture = worker.schedule(
                {
                    runCatching { expireGuidance(updatedNs) }
                        .onFailure { error ->
                            log("CarLife HUD stale check failed=${error.javaClass.simpleName}")
                        }
                },
                STALE_GUIDANCE_MILLIS,
                TimeUnit.MILLISECONDS,
            )
        } catch (_: RejectedExecutionException) {
            // Teardown won the race.
        }
    }

    private fun expireGuidance(updatedNs: Long) {
        synchronized(lock) {
            if (state != SubscriptionState.ACTIVE || lastGuidanceNs != updatedNs) return
            staleFuture = null
            lastGuidanceNs = null
            staleWorker?.shutdown()
            staleWorker = null
            output.clear()
            log("CarLife HUD guidance cleared after timeout")
        }
    }

    private fun cancelStaleCheckLocked(releaseWorker: Boolean = false) {
        staleFuture?.cancel(false)
        staleFuture = null
        if (releaseWorker) {
            staleWorker?.shutdownNow()
            staleWorker = null
        }
    }

    private companion object {
        const val TURN_BY_TURN_MODULE_ID = 0
        const val NAVIGATION_MODULE_ID = 2
        const val NAVIGATION_STATUS_IDLE = 0
        const val NAVIGATION_STATUS_START = 1
        const val NAVIGATION_STATUS_STOP = 2
        const val ACTION_SHOW = 1
        const val ACTION_UPDATE = 2
        const val ACTION_HIDE = 3
        const val STALE_GUIDANCE_MILLIS = 30_000L
        const val STALE_GUIDANCE_NS = STALE_GUIDANCE_MILLIS * 1_000_000L
        val SUBSCRIPTION_PAYLOAD = CarLifeProtoCodec.encode(
            CarLifeSubscriptionList(
                modules = listOf(
                    CarLifeSubscriptionModule(moduleId = TURN_BY_TURN_MODULE_ID),
                ),
            ),
        )
    }
}
