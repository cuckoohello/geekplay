package com.geekplay

import java.io.Closeable

internal sealed interface CarPlayStopOperation {
    val reason: String

    data class SwitchProtocol(
        val target: ProjectionLaunchTarget,
    ) : CarPlayStopOperation {
        override val reason: String =
            "projection protocol changed to ${target.methodKey.protocol.value}"
    }

    data object Disconnect : CarPlayStopOperation {
        override val reason: String = "user disconnect"
    }

    data object ExitApplication : CarPlayStopOperation {
        override val reason: String = "exit application"
    }
}

internal data class CarPlayStopCompletion(
    val operation: CarPlayStopOperation,
    val outcome: CarPlaySessionStopOutcome,
)

/**
 * Owns the single asynchronous stop transaction for CarPlay host actions.
 *
 * [CarPlaySessionController] remains the session-stop owner. This concrete sidecar only retains the
 * exact action that requested that stop, prevents a second action from joining the same callback,
 * and rejects a late callback after the host closes. The completion callback is part of the same
 * short critical section as close, so close is a barrier: no host action can publish after it
 * returns.
 */
internal class CarPlayStopTransactionController(
    private val canStart: () -> Boolean,
    private val stopSession: ((CarPlaySessionStopOutcome) -> Unit) -> Unit,
    private val onStarting: (CarPlayStopOperation) -> Unit,
    private val onCompleted: (CarPlayStopCompletion) -> Unit,
) : Closeable {
    private val stateLock = Any()
    private var pending: CarPlayStopOperation? = null
    private var closed = false

    val inProgress: Boolean
        get() = synchronized(stateLock) { pending != null }

    fun switchProtocol(target: ProjectionLaunchTarget): Boolean =
        start(CarPlayStopOperation.SwitchProtocol(target))

    fun disconnect(): Boolean =
        start(CarPlayStopOperation.Disconnect)

    fun exitApplication(): Boolean =
        start(CarPlayStopOperation.ExitApplication)

    private fun start(operation: CarPlayStopOperation): Boolean {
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

    private fun complete(outcome: CarPlaySessionStopOutcome) {
        synchronized(stateLock) {
            val expected = pending ?: return
            pending = null
            if (!closed) {
                onCompleted(
                    CarPlayStopCompletion(
                        operation = expected,
                        outcome = outcome,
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
