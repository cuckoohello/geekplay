package com.geekplay

import com.geekplay.vehicle.lighting.DaytimeRunningLightController
import com.geekplay.vehicle.lighting.DaytimeRunningLightSnapshot
import com.geekplay.vehicle.lighting.DaytimeRunningLightState
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateStatus
import com.geekplay.vehicle.lighting.VehicleControlAvailability
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal enum class DaytimeRunningLightControlFailure {
    READ_UNAVAILABLE,
    POWER_STATE_NOT_READY,
    COMMAND_REJECTED,
    NOT_CONFIRMED,
}

internal sealed interface DaytimeRunningLightControlState {
    data object Unsupported : DaytimeRunningLightControlState

    data class Loading(
        val previous: DaytimeRunningLightSnapshot?,
    ) : DaytimeRunningLightControlState

    data class Ready(
        val snapshot: DaytimeRunningLightSnapshot,
    ) : DaytimeRunningLightControlState

    data class Updating(
        val snapshot: DaytimeRunningLightSnapshot,
        val target: DaytimeRunningLightState,
    ) : DaytimeRunningLightControlState

    data class Failed(
        val snapshot: DaytimeRunningLightSnapshot?,
        val failure: DaytimeRunningLightControlFailure,
    ) : DaytimeRunningLightControlState
}

internal enum class DaytimeRunningLightCommandResult {
    ACCEPTED,
    ALREADY_APPLIED,
    UNSUPPORTED,
    BUSY,
    STATE_UNAVAILABLE,
    POWER_STATE_UNAVAILABLE,
    POWER_STATE_NOT_READY,
    CLOSED,
}

internal fun interface DaytimeRunningLightControlObserver {
    fun onStateChanged(state: DaytimeRunningLightControlState)
}

internal class DaytimeRunningLightCoordinator internal constructor(
    private val controller: DaytimeRunningLightController?,
    private val workerExecutor: Executor,
    private val callbackExecutor: Executor,
    private val closeWorker: () -> Unit = {},
) : Closeable {
    private class Registration(
        val observer: DaytimeRunningLightControlObserver,
    ) {
        val active = AtomicBoolean(true)
    }

    private val lock = Any()
    private val observers = linkedSetOf<Registration>()
    private var currentState: DaytimeRunningLightControlState =
        if (controller == null) {
            DaytimeRunningLightControlState.Unsupported
        } else {
            DaytimeRunningLightControlState.Loading(previous = null)
        }
    private var operationInFlight = false
    private var closed = false

    val state: DaytimeRunningLightControlState
        get() = synchronized(lock) { currentState }

    fun observe(observer: DaytimeRunningLightControlObserver): Closeable {
        val registration = Registration(observer)
        val initial = synchronized(lock) {
            if (closed) return Closeable {}
            observers += registration
            currentState
        }
        dispatch(registration, initial)
        return Closeable {
            registration.active.set(false)
            synchronized(lock) {
                observers -= registration
            }
        }
    }

    fun refresh(): DaytimeRunningLightCommandResult {
        val selectedController: DaytimeRunningLightController
        val loading: DaytimeRunningLightControlState.Loading
        synchronized(lock) {
            if (closed) return DaytimeRunningLightCommandResult.CLOSED
            selectedController =
                controller ?: return DaytimeRunningLightCommandResult.UNSUPPORTED
            if (operationInFlight) return DaytimeRunningLightCommandResult.BUSY
            operationInFlight = true
            loading = DaytimeRunningLightControlState.Loading(currentState.snapshot)
            currentState = loading
        }
        publish(loading)
        executeWorker {
            val snapshot = runCatching(selectedController::read).getOrNull()
            complete(
                snapshot?.let(DaytimeRunningLightControlState::Ready)
                    ?: DaytimeRunningLightControlState.Failed(
                        snapshot = loading.previous,
                        failure = DaytimeRunningLightControlFailure.READ_UNAVAILABLE,
                    ),
            )
        }
        return DaytimeRunningLightCommandResult.ACCEPTED
    }

    fun setEnabled(enabled: Boolean): DaytimeRunningLightCommandResult {
        val selectedController: DaytimeRunningLightController
        val snapshot: DaytimeRunningLightSnapshot
        val target =
            if (enabled) DaytimeRunningLightState.ON else DaytimeRunningLightState.OFF
        val updating: DaytimeRunningLightControlState.Updating
        synchronized(lock) {
            if (closed) return DaytimeRunningLightCommandResult.CLOSED
            selectedController =
                controller ?: return DaytimeRunningLightCommandResult.UNSUPPORTED
            if (operationInFlight) return DaytimeRunningLightCommandResult.BUSY
            snapshot =
                currentState.snapshot
                    ?: return DaytimeRunningLightCommandResult.STATE_UNAVAILABLE
            when (snapshot.controlAvailability) {
                VehicleControlAvailability.POWER_STATE_UNAVAILABLE ->
                    return DaytimeRunningLightCommandResult.POWER_STATE_UNAVAILABLE
                VehicleControlAvailability.POWER_STATE_NOT_READY ->
                    return DaytimeRunningLightCommandResult.POWER_STATE_NOT_READY
                VehicleControlAvailability.AVAILABLE -> Unit
            }
            if (snapshot.state == target) {
                return DaytimeRunningLightCommandResult.ALREADY_APPLIED
            }
            operationInFlight = true
            updating = DaytimeRunningLightControlState.Updating(snapshot, target)
            currentState = updating
        }
        publish(updating)
        executeWorker {
            val result = runCatching {
                selectedController.update(target)
            }.getOrNull()
            complete(result.toControlState(snapshot))
        }
        return DaytimeRunningLightCommandResult.ACCEPTED
    }

    override fun close() {
        val registrations = synchronized(lock) {
            if (closed) return
            closed = true
            operationInFlight = false
            observers.toList().also { observers.clear() }
        }
        registrations.forEach { it.active.set(false) }
        runCatching(closeWorker)
    }

    private fun executeWorker(operation: () -> Unit) {
        runCatching {
            workerExecutor.execute(operation)
        }.onFailure {
            complete(
                DaytimeRunningLightControlState.Failed(
                    snapshot = state.snapshot,
                    failure = DaytimeRunningLightControlFailure.READ_UNAVAILABLE,
                ),
            )
        }
    }

    private fun complete(next: DaytimeRunningLightControlState) {
        synchronized(lock) {
            if (closed) return
            operationInFlight = false
            currentState = next
        }
        publish(next)
    }

    private fun publish(state: DaytimeRunningLightControlState) {
        val registrations = synchronized(lock) {
            if (closed) return
            observers.toList()
        }
        registrations.forEach { dispatch(it, state) }
    }

    private fun dispatch(
        registration: Registration,
        state: DaytimeRunningLightControlState,
    ) {
        runCatching {
            callbackExecutor.execute {
                val deliver = registration.active.get() && synchronized(lock) {
                    !closed && registration in observers
                }
                if (deliver) registration.observer.onStateChanged(state)
            }
        }
    }

    companion object {
        fun create(
            controller: DaytimeRunningLightController?,
            callbackExecutor: Executor,
        ): DaytimeRunningLightCoordinator {
            val worker = Executors.newSingleThreadExecutor { task ->
                Thread(task, "vehicle-daytime-running-light").apply { isDaemon = true }
            }
            return DaytimeRunningLightCoordinator(
                controller = controller,
                workerExecutor = worker,
                callbackExecutor = callbackExecutor,
                closeWorker = worker::shutdownNow,
            )
        }
    }
}

private val DaytimeRunningLightControlState.snapshot: DaytimeRunningLightSnapshot?
    get() = when (this) {
        DaytimeRunningLightControlState.Unsupported -> null
        is DaytimeRunningLightControlState.Loading -> previous
        is DaytimeRunningLightControlState.Ready -> snapshot
        is DaytimeRunningLightControlState.Updating -> snapshot
        is DaytimeRunningLightControlState.Failed -> snapshot
    }

private fun com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateResult?
    .toControlState(
        previous: DaytimeRunningLightSnapshot,
    ): DaytimeRunningLightControlState {
    val result = this
        ?: return DaytimeRunningLightControlState.Failed(
            snapshot = previous,
            failure = DaytimeRunningLightControlFailure.READ_UNAVAILABLE,
        )
    return when (result.status) {
        DaytimeRunningLightUpdateStatus.APPLIED,
        DaytimeRunningLightUpdateStatus.ALREADY_APPLIED,
        -> result.snapshot?.let(DaytimeRunningLightControlState::Ready)
            ?: DaytimeRunningLightControlState.Failed(
                snapshot = previous,
                failure = DaytimeRunningLightControlFailure.READ_UNAVAILABLE,
            )
        DaytimeRunningLightUpdateStatus.POWER_STATE_NOT_READY ->
            DaytimeRunningLightControlState.Failed(
                snapshot = result.snapshot ?: previous,
                failure = DaytimeRunningLightControlFailure.POWER_STATE_NOT_READY,
            )
        DaytimeRunningLightUpdateStatus.COMMAND_REJECTED ->
            DaytimeRunningLightControlState.Failed(
                snapshot = result.snapshot ?: previous,
                failure = DaytimeRunningLightControlFailure.COMMAND_REJECTED,
            )
        DaytimeRunningLightUpdateStatus.NOT_CONFIRMED ->
            DaytimeRunningLightControlState.Failed(
                snapshot = result.snapshot ?: previous,
                failure = DaytimeRunningLightControlFailure.NOT_CONFIRMED,
            )
        DaytimeRunningLightUpdateStatus.UNAVAILABLE ->
            DaytimeRunningLightControlState.Failed(
                snapshot = result.snapshot ?: previous,
                failure = DaytimeRunningLightControlFailure.READ_UNAVAILABLE,
            )
    }
}
