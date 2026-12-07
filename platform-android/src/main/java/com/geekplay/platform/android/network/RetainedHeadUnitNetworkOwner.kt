package com.geekplay.platform.android.network

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One physical head-unit network owner shared across projection protocol lifetimes.
 *
 * A protocol borrows one lease at a time. Closing is immediate unless [retainForReconnect]
 * explicitly transfers a Wi-Fi Direct lease back for a bounded reconnect window, or a display
 * reconfiguration hands back its unchanged network. A competing
 * protocol calls [releaseRetained] before opening transport, preventing cross-protocol races.
 * Discovery and bootstrap policy stay protocol-owned.
 */
class RetainedHeadUnitNetworkOwner internal constructor(
    private val adapter: HeadUnitNetworkAdapter,
    private val retentionMillis: Long,
    private val nowNanos: () -> Long,
    private val scheduleExpiry: (Long, () -> Unit) -> Unit,
) {
    constructor(adapter: HeadUnitNetworkAdapter) : this(
        adapter, DEFAULT_RETENTION_MILLIS, System::nanoTime,
        { delay, task -> expiryExecutor.schedule(task, delay, TimeUnit.MILLISECONDS); Unit },
    )

    constructor(context: Context) : this(AndroidHeadUnitNetworkAdapterFactory.create(context))

    val retentionWindowMillis: Long
        get() = retentionMillis

    private data class Retained(
        val request: HeadUnitNetworkRequest,
        val physical: HeadUnitNetworkLease,
        val expiresAt: Long,
        val displayChange: Boolean,
    )

    private var active: Borrowed? = null
    private var retained: Retained? = null
    private var releaseFailure: HeadUnitNetworkException? = null

    @Synchronized
    fun acquire(
        request: HeadUnitNetworkRequest,
        deadline: HeadUnitNetworkDeadline,
        onEvent: (String) -> Unit = {},
    ): HeadUnitNetworkLease {
        releaseFailure?.let { throw it }
        check(active == null) { "Head-unit network is already borrowed" }
        val previous = retained
        if (previous != null) {
            val reusable = previous.request == request &&
                nowNanos() < previous.expiresAt &&
                previous.physical.isValidForReuse(deadline)
            if (reusable) {
                retained = null
                onEvent("wireless network reused after live ${if (previous.physical.endpoint.backend == HeadUnitNetworkBackend.WIFI_DIRECT) "group" else "hotspot"} validation")
                return Borrowed(request, previous.physical).also { active = it }
            }
            releaseRetained()
        }
        val physical = try {
            adapter.acquire(request, deadline)
        } catch (error: HeadUnitNetworkException) {
            if (error.reason == HeadUnitNetworkFailureReason.RELEASE_FAILED) releaseFailure = error
            throw error
        }
        return Borrowed(request, physical).also { active = it }
    }

    /** Invalidates the controller's handle. No listener, media or protocol session is retained. */
    @Synchronized
    fun retainForReconnect(lease: HeadUnitNetworkLease): Boolean = retain(lease, displayChange = false)

    @Synchronized
    fun retainForDisplayChange(lease: HeadUnitNetworkLease): Boolean = retain(lease, displayChange = true)

    private fun retain(lease: HeadUnitNetworkLease, displayChange: Boolean): Boolean {
        val borrowed = active?.takeIf { it === lease } ?: return false
        if (!displayChange && borrowed.endpoint.backend != HeadUnitNetworkBackend.WIFI_DIRECT) return false
        check(retained == null)
        val idle = Retained(
            borrowed.request,
            borrowed.physical,
            nowNanos() + TimeUnit.MILLISECONDS.toNanos(retentionMillis),
            displayChange,
        )
        active = null
        borrowed.outcome = HeadUnitNetworkRestoreOutcome()
        retained = idle
        try {
            scheduleExpiry(retentionMillis) { expire(idle) }
        } catch (error: RuntimeException) {
            // Scheduling failure must not leave an unbounded idle network.
            releaseRetained()
            throw error
        }
        return true
    }

    @Synchronized
    fun releaseDisplayHandoff() {
        if (retained?.displayChange == true) releaseRetained()
    }

    /** Barrier used by the next protocol's worker before opening its transport. */
    @Synchronized
    fun releaseRetained() {
        releaseFailure?.let { throw it }
        check(active == null) { "Cannot switch protocol while a protocol owns the network" }
        val idle = retained ?: return
        val outcome = idle.physical.close()
        requireReleased(outcome)
        retained = null
    }

    @Synchronized
    private fun expire(expected: Retained) {
        if (retained !== expected) return
        try {
            releaseRetained()
        } catch (error: Exception) {
            if (releaseFailure == null) {
                releaseFailure = HeadUnitNetworkException(
                    HeadUnitNetworkFailureReason.RELEASE_FAILED,
                    "Could not release retained head-unit network",
                    error,
                )
            }
        }
    }

    private fun requireReleased(outcome: HeadUnitNetworkRestoreOutcome) {
        if (!outcome.completed) {
            val error = networkReleaseFailure(outcome)
            releaseFailure = error
            throw error
        }
    }

    private fun networkReleaseFailure(outcome: HeadUnitNetworkRestoreOutcome) =
        HeadUnitNetworkException(
            HeadUnitNetworkFailureReason.RELEASE_FAILED,
            outcome.failures.joinToString(prefix = "Could not release head-unit network: ") {
                "${it.resource}: ${it.detail}"
            },
        )

    private inner class Borrowed(
        val request: HeadUnitNetworkRequest,
        val physical: HeadUnitNetworkLease,
    ) : HeadUnitNetworkLease {
        override val endpoint get() = physical.endpoint
        var outcome: HeadUnitNetworkRestoreOutcome? = null

        override fun isValidForReuse(deadline: HeadUnitNetworkDeadline): Boolean =
            synchronized(this@RetainedHeadUnitNetworkOwner) {
                active === this && physical.isValidForReuse(deadline)
            }

        override fun close(): HeadUnitNetworkRestoreOutcome =
            synchronized(this@RetainedHeadUnitNetworkOwner) {
            outcome?.let { return@synchronized it }
            check(active === this)
            physical.close().also {
                outcome = it
                if (it.completed) active = null
                else {
                    releaseFailure = networkReleaseFailure(it)
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_RETENTION_MILLIS = 120_000L

        val expiryExecutor = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "projection-network-expiry").apply { isDaemon = true }
        }
    }
}
