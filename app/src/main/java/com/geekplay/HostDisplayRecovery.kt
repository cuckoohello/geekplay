package com.geekplay

import com.geekplay.ui.host.HostDisplayRecoveryStage

/** Presentation only: the protocol still owns restart, retry and disconnect. */
internal class HostDisplayRecovery(private val nanoTime: () -> Long = System::nanoTime) {
    var stage: HostDisplayRecoveryStage? = null
        private set
    var failure: Failure? = null
        private set
    private var startedAt = 0L
    private var waitingForFrameSince: Long? = null

    enum class Failure { CONNECTION, CONNECTION_TIMEOUT, FRAME_TIMEOUT }

    fun start(startedAtNanos: Long = nanoTime()) {
        startedAt = startedAtNanos
        waitingForFrameSince = null
        stage = HostDisplayRecoveryStage.RECONNECTING
        failure = null
    }

    fun clear() {
        stage = null
        failure = null
        waitingForFrameSince = null
    }

    fun observe(connectionFailed: Boolean, streamReady: Boolean, firstFrameAt: Long?) {
        if (stage == null || stage == HostDisplayRecoveryStage.FAILED) return
        if (streamReady && firstFrameAt != null && firstFrameAt >= startedAt) {
            clear()
            return
        }
        val now = nanoTime()
        waitingForFrameSince = if (streamReady) waitingForFrameSince ?: now else null
        failure = when {
            connectionFailed -> Failure.CONNECTION
            waitingForFrameSince?.let { now - it >= FRAME_TIMEOUT_NANOS } == true -> Failure.FRAME_TIMEOUT
            !streamReady && now - startedAt >= RECONNECT_TIMEOUT_NANOS -> Failure.CONNECTION_TIMEOUT
            else -> null
        }
        stage = when {
            failure != null -> HostDisplayRecoveryStage.FAILED
            streamReady -> HostDisplayRecoveryStage.WAITING_FOR_FRAME
            else -> HostDisplayRecoveryStage.RECONNECTING
        }
    }

    private companion object {
        // The wireless protocol can spend 40 seconds before trying IPv4 on the same network.
        const val RECONNECT_TIMEOUT_NANOS = 90_000_000_000L
        const val FRAME_TIMEOUT_NANOS = 15_000_000_000L
    }
}
