package com.geekplay

import android.os.Handler
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.StopProjectionResult
import com.geekplay.media.MediaMetricsMonitor
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.orchestration.CarPlayFailure
import com.geekplay.orchestration.CarPlayStatus
import com.geekplay.protocol.carplay.AttachCarPlayResult
import com.geekplay.protocol.carplay.CarPlayConnection
import com.geekplay.protocol.carplay.CarPlayLaunchRequest
import com.geekplay.protocol.carplay.CarPlaySessionObserver
import com.geekplay.protocol.carplay.ReconcileCarPlayResult
import com.geekplay.protocol.carplay.StartCarPlayResult
import com.geekplay.protocol.carplay.attachCarPlay
import com.geekplay.protocol.carplay.reconcileCarPlay
import com.geekplay.protocol.carplay.startCarPlay
import com.geekplay.protocol.carplay.startRecoveryCarPlay
import com.geekplay.protocol.carplay.stop
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.vehicle.DisplaySize
import java.io.Closeable
import java.util.concurrent.Executor

internal data class CarPlaySessionAttachment(
    val displaySize: DisplaySize,
    val reusedAirPlayService: Boolean,
)

internal sealed interface CarPlaySessionStartOutcome {
    data class Attached(val attachment: CarPlaySessionAttachment) :
        CarPlaySessionStartOutcome

    data object Busy : CarPlaySessionStartOutcome
    data class Failed(val error: Throwable) : CarPlaySessionStartOutcome
}

internal sealed interface CarPlaySessionReconcileOutcome {
    data object Accepted : CarPlaySessionReconcileOutcome
    data object Unchanged : CarPlaySessionReconcileOutcome
    data object NoConnection : CarPlaySessionReconcileOutcome
    data object LostOwnership : CarPlaySessionReconcileOutcome
}

internal data class CarPlaySessionStopOutcome(
    val result: StopProjectionResult,
    val clean: Boolean,
)

internal interface CarPlaySessionControllerObserver {
    fun onSessionActive() = Unit
    fun onSessionEnded() = Unit
    fun onHostUiRequested() = Unit
    fun onTransportError(failure: CarPlayFailure) = Unit
    fun onStatus(status: CarPlayStatus) = Unit
    fun onScreenStreamChanged(active: Boolean) = Unit
    fun onStartupVideoChanged() = Unit
    fun onDebugLog(generation: Long, message: String) = Unit
}

/**
 * Owns the host attachment and observer generation for one CarPlay session.
 *
 * [ProjectionApplication] remains the only projection-resource owner. This concrete CarPlay
 * sidecar owns presentation mounting, aggregate screen-stream state, stale-observer rejection and
 * the one asynchronous stop transaction. Launch eligibility and user-facing policy remain in the
 * coordinator.
 */
internal class CarPlaySessionController(
    private val application: ProjectionApplication,
    private val presentations: HostProtocolPresentationMountController,
    private val mainHandler: Handler,
    private val worker: Executor,
    private val observer: CarPlaySessionControllerObserver,
    private val warningTimeoutMillis: Long,
) : Closeable {
    private val stateLock = Any()
    private var connection: CarPlayConnection? = null
    private var generation = 0L
    private var activeGeneration: Long? = null
    private val screenStreamTypes = mutableSetOf<Int>()
    private var closed = false
    private var stopInProgress = false
    private val stopCallbacks =
        mutableListOf<(CarPlaySessionStopOutcome) -> Unit>()

    val hasConnection: Boolean
        get() = synchronized(stateLock) { connection != null }

    val activeMethod: ConnectionMethodKey?
        get() = synchronized(stateLock) { connection?.connectionMethod }

    val screenStreamActive: Boolean
        get() = synchronized(stateLock) { screenStreamTypes.isNotEmpty() }

    val startupVideo get() = synchronized(stateLock) { connection }?.startupVideo

    val displaySize: DisplaySize?
        get() = synchronized(stateLock) { connection?.displaySize }

    fun mediaEvidence() = synchronized(stateLock) { connection }?.mediaEvidence()
    fun networkEvidence() = synchronized(stateLock) { connection }?.networkEvidence()
    fun currentLaunchRequest() = synchronized(stateLock) { connection }?.currentLaunchRequest()
    fun showVideoTrialHome(trial: com.geekplay.protocol.carplay.CarPlayVideoTrial) =
        synchronized(stateLock) { connection }?.showVideoTrialHome(trial) == true

    val observerGeneration: Long
        get() = synchronized(stateLock) { generation }

    val stopping: Boolean
        get() = synchronized(stateLock) { stopInProgress }

    fun start(request: CarPlayLaunchRequest): CarPlaySessionStartOutcome {
        val observerGeneration = beginObserverGeneration()
            ?: return CarPlaySessionStartOutcome.Busy
        return when (
            val result = application.startCarPlay(
                request = request,
                observer = sessionObserver(observerGeneration),
            )
        ) {
            StartCarPlayResult.Busy -> {
                invalidateObserver(observerGeneration)
                CarPlaySessionStartOutcome.Busy
            }
            is StartCarPlayResult.Failed -> {
                invalidateObserver(observerGeneration)
                CarPlaySessionStartOutcome.Failed(result.error)
            }
            is StartCarPlayResult.Started ->
                CarPlaySessionStartOutcome.Attached(
                    attach(result.connection, observerGeneration),
                )
        }
    }

    fun adopt(): CarPlaySessionStartOutcome {
        synchronized(stateLock) {
            connection?.let {
                return CarPlaySessionStartOutcome.Attached(it.attachment())
            }
        }
        val observerGeneration = beginObserverGeneration()
            ?: return CarPlaySessionStartOutcome.Busy
        return when (
            val result = application.attachCarPlay(sessionObserver(observerGeneration))
        ) {
            AttachCarPlayResult.NoSession -> {
                invalidateObserver(observerGeneration)
                CarPlaySessionStartOutcome.Busy
            }
            is AttachCarPlayResult.Attached ->
                CarPlaySessionStartOutcome.Attached(
                    attach(result.connection, observerGeneration),
                )
        }
    }

    fun startRecovery(
        caseId: ProjectionRecoveryCaseId,
        request: CarPlayLaunchRequest,
    ): CarPlaySessionStartOutcome {
        val observerGeneration = beginObserverGeneration()
            ?: return CarPlaySessionStartOutcome.Busy
        return when (
            val result = application.startRecoveryCarPlay(
                caseId = caseId,
                request = request,
                observer = sessionObserver(observerGeneration),
            )
        ) {
            StartCarPlayResult.Busy -> {
                invalidateObserver(observerGeneration)
                CarPlaySessionStartOutcome.Busy
            }
            is StartCarPlayResult.Failed -> {
                invalidateObserver(observerGeneration)
                CarPlaySessionStartOutcome.Failed(result.error)
            }
            is StartCarPlayResult.Started ->
                CarPlaySessionStartOutcome.Attached(
                    attach(result.connection, observerGeneration),
                )
        }
    }

    fun reconcile(request: CarPlayLaunchRequest, displayOnly: Boolean = false): CarPlaySessionReconcileOutcome {
        val expected = synchronized(stateLock) { connection }
            ?: return CarPlaySessionReconcileOutcome.NoConnection
        return when (application.reconcileCarPlay(expected, request, displayOnly)) {
            ReconcileCarPlayResult.Accepted ->
                CarPlaySessionReconcileOutcome.Accepted
            ReconcileCarPlayResult.Unchanged -> CarPlaySessionReconcileOutcome.Unchanged
            ReconcileCarPlayResult.NoSession,
            ReconcileCarPlayResult.NotOwner,
            -> {
                detachHostConnection()
                CarPlaySessionReconcileOutcome.LostOwnership
            }
        }
    }

    fun setNightMode(night: Boolean) {
        synchronized(stateLock) { connection }
            ?.presentation
            ?.setNightMode(night)
    }

    fun setMediaMetricsMonitor(monitor: MediaMetricsMonitor?) {
        synchronized(stateLock) { connection }
            ?.presentation
            ?.setMediaMetricsMonitor(monitor)
    }

    fun stop(after: (CarPlaySessionStopOutcome) -> Unit) {
        synchronized(stateLock) {
            if (closed) return
            stopCallbacks += after
            if (stopInProgress) return
            stopInProgress = true
        }
        val expected = detachHostConnection()
        worker.execute {
            val result = application.stop(
                expected = expected,
                warningTimeoutMillis = warningTimeoutMillis,
            )
            val outcome = CarPlaySessionStopOutcome(
                result = result,
                clean = result == StopProjectionResult.NoSession ||
                    result is StopProjectionResult.Stopped,
            )
            synchronized(stateLock) {
                stopInProgress = false
                if (closed) {
                    stopCallbacks.clear()
                } else {
                    val callbacks = stopCallbacks.toList()
                    stopCallbacks.clear()
                    callbacks.forEach { it(outcome) }
                }
            }
        }
    }

    override fun close() {
        synchronized(stateLock) {
            if (closed) return
            closed = true
            stopCallbacks.clear()
        }
        detachHostConnection()
    }

    private fun attach(
        next: CarPlayConnection,
        observerGeneration: Long,
    ): CarPlaySessionAttachment {
        synchronized(stateLock) {
            check(!closed && activeGeneration == observerGeneration) {
                "Stale CarPlay presentation cannot be attached"
            }
        }
        presentations.mount(next.presentation)
        synchronized(stateLock) {
            connection = next
            screenStreamTypes.clear()
        }
        return next.attachment()
    }

    internal fun detachHostConnection(): CarPlayConnection? {
        val (previous, streamWasActive) = synchronized(stateLock) {
            generation += 1
            activeGeneration = null
            val wasActive = screenStreamTypes.isNotEmpty()
            screenStreamTypes.clear()
            Pair(connection.also { connection = null }, wasActive)
        }
        previous?.let { presentations.unmount(it.presentation) }
        if (streamWasActive) observer.onScreenStreamChanged(false)
        return previous
    }

    private fun beginObserverGeneration(): Long? = synchronized(stateLock) {
        if (closed || stopInProgress || connection != null) return null
        generation += 1
        generation.also { activeGeneration = it }
    }

    private fun invalidateObserver(observerGeneration: Long) {
        synchronized(stateLock) {
            if (activeGeneration == observerGeneration) {
                activeGeneration = null
            }
        }
    }

    private fun sessionObserver(observerGeneration: Long): CarPlaySessionObserver =
        object : CarPlaySessionObserver {
            override fun onSessionActive() =
                postIfCurrent(observerGeneration, observer::onSessionActive)

            override fun onSessionEnded() =
                postIfCurrent(observerGeneration) {
                    clearScreenStreams()
                    observer.onSessionEnded()
                }

            override fun onHostUiRequested() =
                postIfCurrent(observerGeneration, observer::onHostUiRequested)

            override fun onTransportError(failure: CarPlayFailure) =
                postIfCurrent(observerGeneration) {
                    clearScreenStreams()
                    observer.onTransportError(failure)
                }

            override fun onStatus(status: CarPlayStatus) =
                postIfCurrent(observerGeneration) {
                    observer.onStatus(status)
                }

            override fun onScreenStreamChanged(type: Int, active: Boolean) =
                postIfCurrent(observerGeneration) {
                    val screenActive = synchronized(stateLock) {
                        if (active) {
                            screenStreamTypes += type
                        } else {
                            screenStreamTypes -= type
                        }
                        screenStreamTypes.isNotEmpty()
                    }
                    observer.onScreenStreamChanged(screenActive)
                }

            override fun onStartupVideoChanged() =
                postIfCurrent(observerGeneration, observer::onStartupVideoChanged)

            override fun onDebugLog(message: String) {
                // Protocol debug output can be frequent. Keep it off the Android main queue; the
                // logger owns its bounded writer queue and UI batching.
                if (isCurrent(observerGeneration)) {
                    observer.onDebugLog(observerGeneration, message)
                }
            }
        }

    private fun clearScreenStreams() {
        synchronized(stateLock) {
            screenStreamTypes.clear()
        }
        observer.onScreenStreamChanged(false)
    }

    private fun postIfCurrent(
        observerGeneration: Long,
        action: () -> Unit,
    ) {
        mainHandler.post {
            if (isCurrent(observerGeneration)) action()
        }
    }

    private fun isCurrent(observerGeneration: Long): Boolean =
        synchronized(stateLock) {
            !closed && activeGeneration == observerGeneration
        }

    private fun CarPlayConnection.attachment(): CarPlaySessionAttachment =
        CarPlaySessionAttachment(
            displaySize = displaySize,
            reusedAirPlayService = reusedAirPlayService,
        )
}
