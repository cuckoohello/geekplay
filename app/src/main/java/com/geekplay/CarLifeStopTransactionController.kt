package com.geekplay

import com.geekplay.application.StopProjectionResult
import java.io.Closeable

internal sealed interface CarLifeStopOperation {
    val reason: String

    data class RestartSession(
        val clearVideoGeometry: Boolean,
    ) : CarLifeStopOperation {
        override val reason: String = "session restart"
    }

    data class SwitchProtocol(
        val target: ProjectionLaunchTarget,
    ) : CarLifeStopOperation {
        override val reason: String =
            "projection protocol changed to ${target.methodKey.protocol.value}"
    }

    data object Disconnect : CarLifeStopOperation {
        override val reason: String = "user disconnect"
    }

    data object UsbDetached : CarLifeStopOperation {
        override val reason: String = "USB device detached"
    }

    data object ExitApplication : CarLifeStopOperation {
        override val reason: String = "exit application"
    }
}

internal data class CarLifeStopCompletion(
    val operation: CarLifeStopOperation,
    val result: StopProjectionResult,
) {
    val cleanupFailure: Throwable?
        get() = (result as? StopProjectionResult.Stopped)?.cleanupFailure

    val clean: Boolean
        get() =
            result == StopProjectionResult.NoSession ||
                result is StopProjectionResult.Stopped && cleanupFailure == null
}

/**
 * Owns the single asynchronous stop transaction for CarLife host actions.
 *
 * [CarLifeSessionController] remains the session-stop owner. This concrete sidecar only retains the
 * exact action that requested that stop, prevents a second action from joining the same callback,
 * and rejects a late callback after the host closes. The completion callback is part of the same
 * short critical section as close, so close is a barrier even if a future host invokes completion
 * outside Android's main thread.
 */
internal class CarLifeStopTransactionController(
    private val canStart: () -> Boolean,
    private val stopSession: ((StopProjectionResult) -> Unit) -> Unit,
    private val onStarting: (CarLifeStopOperation) -> Unit,
    private val onCompleted: (CarLifeStopCompletion) -> Unit,
) : Closeable {
    private val stateLock = Any()
    private var pending: CarLifeStopOperation? = null
    private var closed = false

    val inProgress: Boolean
        get() = synchronized(stateLock) { pending != null }

    val switchingProtocol: Boolean
        get() = synchronized(stateLock) {
            pending is CarLifeStopOperation.SwitchProtocol
        }

    fun restartSession(clearVideoGeometry: Boolean): Boolean =
        start(CarLifeStopOperation.RestartSession(clearVideoGeometry))

    fun switchProtocol(target: ProjectionLaunchTarget): Boolean =
        start(CarLifeStopOperation.SwitchProtocol(target))

    fun disconnect(): Boolean =
        start(CarLifeStopOperation.Disconnect)

    fun usbDetached(): Boolean =
        start(CarLifeStopOperation.UsbDetached)

    fun exitApplication(): Boolean =
        start(CarLifeStopOperation.ExitApplication)

    private fun start(operation: CarLifeStopOperation): Boolean {
        val accepted = synchronized(stateLock) {
            if (closed || pending != null || !canStart()) {
                false
            } else {
                pending = operation
                true
            }
        }
        if (!accepted) return false
        onStarting(operation)
        stopSession(::complete)
        return true
    }

    private fun complete(result: StopProjectionResult) {
        synchronized(stateLock) {
            val expected = pending ?: return
            pending = null
            if (!closed) {
                onCompleted(
                    CarLifeStopCompletion(
                        operation = expected,
                        result = result,
                    ),
                )
            }
        }
    }

    override fun close() {
        synchronized(stateLock) {
            closed = true
            pending = null
        }
    }
}
