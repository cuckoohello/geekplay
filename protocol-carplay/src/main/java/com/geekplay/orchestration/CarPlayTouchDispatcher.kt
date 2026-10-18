package com.geekplay.orchestration

import android.os.Process
import android.util.Log
import com.geekplay.airplay.AirPlayContact
import com.geekplay.media.TouchDispatchMetrics
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Preserves contact topology changes while collapsing queued coordinate-only updates.
 *
 * CarPlay HID reports are complete contact snapshots rather than Android action events. A topology
 * change (contact added/removed or down state changed) must remain ordered, while multiple queued
 * snapshots with the same topology only need the latest coordinates.
 */
internal class CarPlayTouchDispatcher(
    private val send: (target: Any, contacts: List<AirPlayContact>) -> Unit,
    capacity: Int = DEFAULT_CAPACITY,
    threadName: String = "carplay-touch",
    private val diagnosticLoggingEnabled: Boolean = false,
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val dropped = AtomicInteger()
    private val metrics = TouchDispatchMetrics()
    private val lock = Any()
    private var pendingCoordinateUpdate: TouchTask? = null
    private var lastSubmittedTarget: Any? = null
    private var lastSubmittedTopology: List<ContactState>? = null
    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(capacity),
        { worker ->
            Thread(
                {
                    runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
                    worker.run()
                },
                threadName,
            ).apply { isDaemon = true }
        },
        rejected@{ rejected, executor ->
            if (executor.isShutdown) return@rejected
            val removed = executor.queue.poll()
            if (removed is TouchTask) {
                removed.onDropped()
                if (diagnosticLoggingEnabled) metrics.recordDropped()
            }
            if (!executor.queue.offer(rejected)) {
                if (rejected is TouchTask) {
                    rejected.onDropped()
                    if (diagnosticLoggingEnabled) metrics.recordDropped()
                }
                return@rejected
            }
            val count = dropped.incrementAndGet()
            if (count == 1 || count % DROP_LOG_INTERVAL == 0) {
                Log.w(TAG, "CarPlay touch queue saturated; droppedOldest=$count")
            }
        },
    )

    init {
        require(capacity > 0)
    }

    fun submit(target: Any, contacts: List<AirPlayContact>): Boolean {
        if (closed.get()) return false
        val snapshot = contacts.toList()
        val topology = snapshot.map { ContactState(it.id, it.down) }
        val coalescible = snapshot.any(AirPlayContact::down)
        val task = synchronized(lock) {
            if (closed.get()) return false
            val boundary =
                lastSubmittedTarget !== target ||
                    lastSubmittedTopology != topology
            lastSubmittedTarget = target
            lastSubmittedTopology = topology
            if (!coalescible) pendingCoordinateUpdate = null
            val pending = pendingCoordinateUpdate
            if (
                coalescible &&
                pending != null &&
                pending.target === target &&
                pending.topology == topology
            ) {
                pending.update(snapshot)
                if (diagnosticLoggingEnabled) {
                    metrics.recordSubmitted(wasCoalesced = true, boundary = false)
                    logMetricsIfDue()
                }
                return true
            }
            if (diagnosticLoggingEnabled) {
                metrics.recordSubmitted(wasCoalesced = false, boundary = boundary)
            }
            TouchTask(target, snapshot, topology, coalescible).also {
                if (coalescible) pendingCoordinateUpdate = it
            }
        }
        return try {
            executor.execute(task)
            true
        } catch (_: RejectedExecutionException) {
            task.onDropped()
            if (diagnosticLoggingEnabled) {
                metrics.recordDropped()
                logMetricsIfDue()
            }
            false
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            pendingCoordinateUpdate = null
            lastSubmittedTarget = null
            lastSubmittedTopology = null
        }
        executor.shutdownNow()
    }

    private inner class TouchTask(
        val target: Any,
        @Volatile private var contacts: List<AirPlayContact>,
        val topology: List<ContactState>,
        private val coalescible: Boolean,
    ) : Runnable {
        @Volatile private var submittedNs =
            if (diagnosticLoggingEnabled) System.nanoTime() else 0L

        fun update(value: List<AirPlayContact>) {
            contacts = value
            if (diagnosticLoggingEnabled) submittedNs = System.nanoTime()
        }

        override fun run() {
            synchronized(lock) {
                if (pendingCoordinateUpdate === this) pendingCoordinateUpdate = null
            }
            if (!closed.get()) {
                send(target, contacts)
                if (diagnosticLoggingEnabled) {
                    metrics.recordDispatched(System.nanoTime() - submittedNs)
                    logMetricsIfDue()
                }
            }
        }

        fun onDropped() {
            if (!coalescible) return
            synchronized(lock) {
                if (pendingCoordinateUpdate === this) pendingCoordinateUpdate = null
            }
        }
    }

    private data class ContactState(
        val id: Int,
        val down: Boolean,
    )

    private fun logMetricsIfDue() {
        if (!diagnosticLoggingEnabled) return
        val snapshot = metrics.snapshotIfDue() ?: return
        if (snapshot.submitted + snapshot.dispatched + snapshot.dropped == 0L) return
        Log.i(
            TAG,
            "CarPlay touch submitted=${snapshot.submitted} " +
                "coalesced=${snapshot.coalesced} dispatched=${snapshot.dispatched} " +
                "dropped=${snapshot.dropped} boundaries=${snapshot.boundaries} " +
                "queueAvgUs=${snapshot.averageQueueLatencyUs} " +
                "queueMaxUs=${snapshot.maxQueueLatencyUs}",
        )
    }

    private companion object {
        const val TAG = "geekplay-usb"
        const val DEFAULT_CAPACITY = 8
        const val DROP_LOG_INTERVAL = 64
    }
}
