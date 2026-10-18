package com.geekplay

import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import java.util.concurrent.Executor

internal data class HeadUnitDiagnosticsState(
    val supported: Boolean,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val snapshot: HeadUnitDiagnosticsSnapshot? = null,
)

internal fun interface HeadUnitDiagnosticsObserver {
    fun onChanged(state: HeadUnitDiagnosticsState)
}

/** One product-level owner for read-only head-unit diagnostics. */
internal class HeadUnitDiagnosticsCoordinator(
    private val provider: HeadUnitDiagnosticsProvider?,
    private val worker: Executor,
    private val callbackExecutor: Executor,
) {
    private val lock = Any()
    private val observers = linkedSetOf<HeadUnitDiagnosticsObserver>()
    private var state = HeadUnitDiagnosticsState(supported = provider != null)

    fun snapshot(): HeadUnitDiagnosticsState = synchronized(lock) { state }

    fun observe(observer: HeadUnitDiagnosticsObserver): java.io.Closeable {
        val current = synchronized(lock) {
            observers += observer
            state
        }
        observer.onChanged(current)
        return java.io.Closeable {
            synchronized(lock) { observers -= observer }
        }
    }

    fun refresh(): Boolean {
        val source = provider ?: return false
        synchronized(lock) {
            if (state.loading) return false
            state = state.copy(loading = true, failed = false)
        }
        publish()
        worker.execute {
            val result = runCatching(source::collect)
            synchronized(lock) {
                state = HeadUnitDiagnosticsState(
                    supported = true,
                    failed = result.isFailure,
                    snapshot = result.getOrNull() ?: state.snapshot,
                )
            }
            publish()
        }
        return true
    }

    private fun publish() {
        val (snapshot, subscribers) = synchronized(lock) { state to observers.toList() }
        callbackExecutor.execute {
            subscribers.forEach { observer ->
                runCatching { observer.onChanged(snapshot) }
            }
        }
    }
}
