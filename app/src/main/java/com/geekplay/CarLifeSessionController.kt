package com.geekplay

import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID
import android.os.Handler
import com.geekplay.application.ProjectionApplication
import com.geekplay.application.ProjectionPhase
import com.geekplay.application.StopProjectionResult
import com.geekplay.configuration.HostAppearance
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.protocol.carlife.AttachCarLifeResult
import com.geekplay.protocol.carlife.CarLifeConnection
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeFailure
import com.geekplay.protocol.carlife.CarLifeLaunchRequest
import com.geekplay.protocol.carlife.CarLifeSessionObserver
import com.geekplay.protocol.carlife.CarLifeStatus
import com.geekplay.protocol.carlife.StartCarLifeResult
import com.geekplay.protocol.carlife.attachCarLife
import com.geekplay.protocol.carlife.startCarLife
import com.geekplay.protocol.carlife.startRecoveryCarLife
import com.geekplay.protocol.carlife.stopCarLife
import com.geekplay.recovery.ProjectionRecoveryCaseId
import com.geekplay.recovery.sourceMethodOrNull
import com.geekplay.vehicle.DisplaySize
import java.io.Closeable
import java.util.concurrent.Executor

internal sealed interface CarLifeSessionStartOutcome {
    data object Attached : CarLifeSessionStartOutcome
    data object Unavailable : CarLifeSessionStartOutcome
    data class Failed(val error: Throwable) : CarLifeSessionStartOutcome
}

internal enum class CarLifeSessionEndDisposition {
    STOPPED,
    RECOVERY_HANDOFF,
}

internal interface CarLifeSessionControllerObserver {
    fun onSessionAttached(displaySize: DisplaySize) = Unit
    fun onSessionEnded(disposition: CarLifeSessionEndDisposition) = Unit
    fun onHostUiRequested() = Unit
    fun onTransportError(error: CarLifeFailure) = Unit
    fun onDebugLog(message: String) = Unit
    fun onStatus(status: CarLifeStatus) = Unit
    fun onScreenStreamChanged(active: Boolean) = Unit
}

/**
 * Owns the host attachment lifetime for one CarLife session.
 *
 * [ProjectionApplication] remains the only projection-resource owner. This controller owns only
 * CarLife's window attachment, observer generation and asynchronous stop transaction; connection
 * policy, recovery presentation and user-visible failures remain in the CarLife coordinator.
 */
internal class CarLifeSessionController(
    private val application: ProjectionApplication,
    private val presentations: HostProtocolPresentationMountController,
    private val mainHandler: Handler,
    private val worker: Executor,
    private val observer: CarLifeSessionControllerObserver,
    private val warningTimeoutMillis: Long,
) : Closeable {
    private var connection: CarLifeConnection? = null
    private var observerGeneration = 0L
    private var activeObserverGeneration: Long? = null
    private var screenStreamActiveState = false
    private var closed = false
    private val stopCallbacks =
        mutableListOf<(StopProjectionResult) -> Unit>()

    var stopInProgress: Boolean = false
        private set

    val hasConnection: Boolean
        get() = connection != null

    val activeMethod: ConnectionMethodKey?
        get() = connection?.connectionMethod

    val isScreenStreamActive: Boolean
        get() = screenStreamActiveState

    val displaySize: DisplaySize?
        get() = connection?.displaySize

    fun mediaEvidence() = connection?.mediaEvidence()
    fun networkEvidence() = connection?.networkEvidence()

    fun updateAppearance(appearance: HostAppearance) {
        connection?.updateAppearance(appearance)
    }

    fun setMediaMetricsMonitor(monitor: com.geekplay.media.MediaMetricsMonitor?) {
        connection?.presentation?.setMediaMetricsMonitor(monitor)
    }

    fun start(request: CarLifeLaunchRequest): CarLifeSessionStartOutcome {
        if (closed || stopInProgress || connection != null) {
            request.closeUnusedEndpoint()
            return CarLifeSessionStartOutcome.Unavailable
        }
        when (application.phase) {
            ProjectionPhase.RUNNING -> {
                request.closeUnusedEndpoint()
                return if (adopt()) {
                    CarLifeSessionStartOutcome.Attached
                } else {
                    CarLifeSessionStartOutcome.Unavailable
                }
            }
            ProjectionPhase.STOPPING,
            ProjectionPhase.RECOVERING,
            -> {
                request.closeUnusedEndpoint()
                return CarLifeSessionStartOutcome.Unavailable
            }
            ProjectionPhase.IDLE -> Unit
        }

        val generation = beginObserverGeneration()
        return when (
            val result = application.startCarLife(
                request = request,
                observer = sessionObserver(generation),
            )
        ) {
            StartCarLifeResult.Busy -> {
                invalidateObserver(generation)
                request.closeUnusedEndpoint()
                CarLifeSessionStartOutcome.Unavailable
            }
            is StartCarLifeResult.Failed -> {
                invalidateObserver(generation)
                request.closeUnusedEndpoint()
                CarLifeSessionStartOutcome.Failed(result.error)
            }
            is StartCarLifeResult.Started -> {
                if (attach(result.connection, generation)) {
                    CarLifeSessionStartOutcome.Attached
                } else {
                    CarLifeSessionStartOutcome.Unavailable
                }
            }
        }
    }

    fun adopt(): Boolean {
        if (closed || stopInProgress) return false
        if (connection != null) return true
        val generation = beginObserverGeneration()
        return when (
            val result = application.attachCarLife(sessionObserver(generation))
        ) {
            AttachCarLifeResult.NoSession -> {
                invalidateObserver(generation)
                false
            }
            is AttachCarLifeResult.Attached ->
                attach(result.connection, generation)
        }
    }

    fun startRecovery(
        caseId: ProjectionRecoveryCaseId,
        request: CarLifeLaunchRequest,
    ): CarLifeSessionStartOutcome {
        if (closed || stopInProgress || connection != null) {
            request.closeUnusedEndpoint()
            return CarLifeSessionStartOutcome.Unavailable
        }
        val generation = beginObserverGeneration()
        return when (
            val result = application.startRecoveryCarLife(
                caseId = caseId,
                request = request,
                observer = sessionObserver(generation),
            )
        ) {
            StartCarLifeResult.Busy -> {
                invalidateObserver(generation)
                request.closeUnusedEndpoint()
                CarLifeSessionStartOutcome.Unavailable
            }
            is StartCarLifeResult.Failed -> {
                invalidateObserver(generation)
                request.closeUnusedEndpoint()
                CarLifeSessionStartOutcome.Failed(result.error)
            }
            is StartCarLifeResult.Started -> {
                if (attach(result.connection, generation)) {
                    CarLifeSessionStartOutcome.Attached
                } else {
                    CarLifeSessionStartOutcome.Unavailable
                }
            }
        }
    }

    fun stop(after: ((StopProjectionResult) -> Unit)? = null) {
        if (closed) return
        after?.let(stopCallbacks::add)
        if (stopInProgress) return
        stopInProgress = true
        val stoppingGeneration = observerGeneration
        val expected = detach()
        worker.execute {
            // A deferred result can arrive before the initial timeout reaches the UI queue.
            var stopDelivered = false
            var deferredFailure: Throwable? = null
            fun reportDeferredFailure(failure: Throwable) {
                if (!closed && observerGeneration == stoppingGeneration) reportCleanupFailure(failure)
            }
            val result = application.stopCarLife(
                expected = expected,
                warningTimeoutMillis = warningTimeoutMillis,
                onDeferredCleanupFailure = { failure ->
                    mainHandler.post {
                        if (stopDelivered) reportDeferredFailure(failure) else deferredFailure = failure
                    }
                },
            )
            mainHandler.post {
                if (closed) {
                    stopCallbacks.clear()
                    return@post
                }
                stopInProgress = false
                val callbacks = stopCallbacks.toList()
                stopCallbacks.clear()
                callbacks.forEach { it(result) }
                stopDelivered = true
                deferredFailure?.let(::reportDeferredFailure)
            }
        }
    }

    private fun reportCleanupFailure(error: Throwable) {
        if (error is CarLifeConnectionException) {
            observer.onTransportError(CarLifeFailure(error.failureKind, error.message))
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        detach()
        stopCallbacks.clear()
    }

    private fun attach(
        next: CarLifeConnection,
        generation: Long,
    ): Boolean {
        if (closed || activeObserverGeneration != generation) {
            next.presentation.close()
            return false
        }
        presentations.mount(next.presentation)
        connection = next
        screenStreamActiveState = false
        observer.onSessionAttached(next.displaySize)
        return true
    }

    internal fun detach(): CarLifeConnection? {
        val previous = connection
        val streamWasActive = screenStreamActiveState
        connection = null
        screenStreamActiveState = false
        activeObserverGeneration = null
        previous?.let { presentations.unmount(it.presentation) }
        if (streamWasActive) observer.onScreenStreamChanged(false)
        return previous
    }

    private fun beginObserverGeneration(): Long {
        observerGeneration += 1
        activeObserverGeneration = observerGeneration
        return observerGeneration
    }

    private fun invalidateObserver(generation: Long) {
        if (activeObserverGeneration == generation) {
            activeObserverGeneration = null
        }
    }

    private fun sessionObserver(generation: Long): CarLifeSessionObserver =
        object : CarLifeSessionObserver {
            override fun onSessionEnded() {
                postIfCurrent(generation) {
                    screenStreamActiveState = false
                    observer.onScreenStreamChanged(false)
                    if (
                        application.recoveryState.sourceMethodOrNull() ==
                        com.geekplay.protocol.carlife.CarLifeConnectionMethods.WIFI_DIRECT
                    ) {
                        detach()
                        observer.onSessionEnded(
                            CarLifeSessionEndDisposition.RECOVERY_HANDOFF,
                        )
                    } else {
                        stop { result ->
                            (result as? StopProjectionResult.Stopped)?.cleanupFailure?.let(::reportCleanupFailure)
                            observer.onSessionEnded(
                                CarLifeSessionEndDisposition.STOPPED,
                            )
                        }
                    }
                }
            }

            override fun onTransportError(error: CarLifeFailure) {
                postIfCurrent(generation) {
                    observer.onTransportError(error)
                }
            }

            override fun onHostUiRequested() {
                postIfCurrent(generation) {
                    observer.onHostUiRequested()
                }
            }

            override fun onDebugLog(message: String) {
                postIfCurrent(generation) {
                    observer.onDebugLog(message)
                }
            }

            override fun onStatus(status: CarLifeStatus) {
                postIfCurrent(generation) {
                    observer.onStatus(status)
                }
            }

            override fun onScreenStreamChanged(active: Boolean) {
                postIfCurrent(generation) {
                    screenStreamActiveState = active
                    observer.onScreenStreamChanged(active)
                }
            }
        }

    private fun postIfCurrent(
        generation: Long,
        action: () -> Unit,
    ) {
        mainHandler.post {
            if (!closed && activeObserverGeneration == generation) {
                action()
            }
        }
    }

    private fun CarLifeLaunchRequest.closeUnusedEndpoint() {
        wirelessEndpointProvider?.close()
    }

}
