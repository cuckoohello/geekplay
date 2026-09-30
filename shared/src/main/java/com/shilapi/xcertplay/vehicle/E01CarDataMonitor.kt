package com.shilapi.xcertplay.vehicle

import android.content.Context
import com.shilapi.xcertplay.transport.VehicleStatusProvider
import com.shilapi.xcertplay.transport.VehicleStatusSnapshot
import java.util.concurrent.atomic.AtomicBoolean

class E01CarDataSubscription internal constructor(
    private val release: () -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean()

    override fun close() {
        if (closed.compareAndSet(false, true)) release()
    }
}

/**
 * Process-wide owner for the GE13 read-only data source.
 *
 * CarPlay and the settings UI acquire independent leases but share one Binder poller. The source is
 * stopped as soon as the last lease closes.
 */
object E01CarDataMonitor : VehicleStatusProvider {
    private val lock = Any()
    private val diagnosticListeners = LinkedHashMap<Long, (String) -> Unit>()
    private var nextListenerId = 0L
    private var provider: E01CarDataProvider? = null

    fun acquire(
        context: Context,
        onDiagnostic: (String) -> Unit = {},
    ): E01CarDataSubscription {
        val listenerId: Long
        synchronized(lock) {
            listenerId = nextListenerId++
            diagnosticListeners[listenerId] = onDiagnostic
            val activeProvider = provider ?: E01CarDataProvider(
                context = context.applicationContext,
                onDiagnostic = ::publishDiagnostic,
            ).also { provider = it }
            activeProvider.start()
        }
        return E01CarDataSubscription { release(listenerId) }
    }

    fun latestData(): E01CarDataSnapshot? =
        synchronized(lock) { provider }?.latestData()

    override fun snapshot(): VehicleStatusSnapshot? =
        synchronized(lock) { provider }?.snapshot()

    private fun release(listenerId: Long) {
        val providerToClose = synchronized(lock) {
            diagnosticListeners.remove(listenerId)
            if (diagnosticListeners.isEmpty()) {
                provider.also { provider = null }
            } else {
                null
            }
        }
        providerToClose?.close()
    }

    private fun publishDiagnostic(message: String) {
        val listeners = synchronized(lock) { diagnosticListeners.values.toList() }
        listeners.forEach { listener -> runCatching { listener(message) } }
    }
}
