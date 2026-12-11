package com.geekplay.usage

import com.geekplay.projection.ConnectionMethodKind

internal data class PendingUsageAttempt(
    val protocol: String,
    val method: ConnectionMethodKind,
    val trigger: UsageTrigger,
    val networkMode: UsageNetworkMode,
)

/**
 * Tracks attempts that have not reached a terminal state yet.
 *
 * A new attempt for the same protocol and transport supersedes the previous one; the caller
 * records the returned attempt as canceled. Terminal states remove the newest matching attempt,
 * so an unrelated protocol cannot steal another protocol's success or failure.
 */
internal class UsageAttemptTracker {
    private val pending = mutableListOf<PendingUsageAttempt>()

    fun begin(attempt: PendingUsageAttempt): List<PendingUsageAttempt> {
        val superseded = pending.filter {
            it.protocol == attempt.protocol && it.method == attempt.method
        }
        pending.removeAll(superseded)
        pending += attempt
        return superseded
    }

    fun complete(
        protocol: String?,
        method: ConnectionMethodKind?,
    ): PendingUsageAttempt? {
        if (protocol == null) return null
        val index = pending.indexOfLast { attempt ->
            attempt.protocol == protocol && (method == null || attempt.method == method)
        }
        return if (index >= 0) pending.removeAt(index) else null
    }

    fun cancelAll(): List<PendingUsageAttempt> {
        val canceled = pending.toList()
        pending.clear()
        return canceled
    }

    fun cancel(
        protocol: String?,
        method: ConnectionMethodKind?,
    ): List<PendingUsageAttempt> {
        if (protocol == null) return cancelAll()
        val canceled = pending.filter { attempt ->
            attempt.protocol == protocol && (method == null || attempt.method == method)
        }
        pending.removeAll(canceled)
        return canceled
    }

    val size: Int
        get() = pending.size
}
