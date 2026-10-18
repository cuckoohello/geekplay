package com.geekplay.protocol.carlife

import android.os.Process
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.Closeable
import java.io.IOException
import java.util.IdentityHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal data class CarLifePendingWrite(
    val stream: BlockingDuplexByteStream,
    val packet: ByteArray,
    val threadPriority: Int = Process.THREAD_PRIORITY_DEFAULT,
)

internal fun carLifeSendThreadPriority(channel: Int): Int = when (channel) {
    CarLifeChannel.COMMAND,
    CarLifeChannel.VIDEO,
    CarLifeChannel.TOUCH,
    -> Process.THREAD_PRIORITY_DISPLAY
    CarLifeChannel.VOICE_RECOGNITION -> Process.THREAD_PRIORITY_AUDIO
    else -> Process.THREAD_PRIORITY_DEFAULT
}

/**
 * Snapshots outbound CarLife frames without running a blocking transport write on the caller.
 * Writes to the same stream remain ordered, while independent wireless channel streams cannot
 * head-of-line block one another. USB resolves every frame to one stream and therefore retains
 * strict global ordering.
 */
internal class CarLifeFrameWriter(
    private val resolve: (CarLifeFrame) -> CarLifePendingWrite?,
    private val onFailure: (Throwable) -> Unit,
    private val maxPendingSends: Int = MAX_PENDING_SENDS,
    private val threadName: String = "carlife-send",
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val terminalFailure = AtomicBoolean(false)
    private val laneSequence = AtomicInteger()
    private val laneLock = Any()
    private val sendLanes =
        IdentityHashMap<BlockingDuplexByteStream, ThreadPoolExecutor>()
    private val failureExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "$threadName-failure").apply { isDaemon = true }
    }

    init {
        require(maxPendingSends > 0) { "maxPendingSends must be positive" }
    }

    /** Returns whether the frame was accepted for an ordered write. */
    fun send(frame: CarLifeFrame): Boolean {
        if (closed.get() || terminalFailure.get()) return false
        val pending = try {
            resolve(frame)
        } catch (_: IllegalArgumentException) {
            return false
        } catch (error: Throwable) {
            failAsync(error)
            return false
        } ?: return false
        if (closed.get() || terminalFailure.get()) return false
        val lane = laneFor(pending.stream, pending.threadPriority) ?: return false
        if (closed.get() || terminalFailure.get()) return false
        return try {
            lane.execute write@{
                if (closed.get() || terminalFailure.get()) return@write
                try {
                    pending.stream.send(pending.packet)
                } catch (error: Throwable) {
                    fail(error)
                }
            }
            true
        } catch (error: RejectedExecutionException) {
            if (!closed.get()) {
                failAsync(IOException("CarLife send queue is full", error))
            }
            false
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val lanes = synchronized(laneLock) {
            sendLanes.values.toList().also { sendLanes.clear() }
        }
        lanes.forEach(ThreadPoolExecutor::shutdownNow)
        failureExecutor.shutdownNow()
    }

    private fun laneFor(
        stream: BlockingDuplexByteStream,
        threadPriority: Int,
    ): ThreadPoolExecutor? =
        synchronized(laneLock) {
            if (closed.get() || terminalFailure.get()) return@synchronized null
            sendLanes[stream]?.let { return@synchronized it }
            ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                ArrayBlockingQueue(maxPendingSends),
                { task ->
                    Thread(
                        {
                            runCatching { Process.setThreadPriority(threadPriority) }
                            task.run()
                        },
                        "$threadName-${laneSequence.incrementAndGet()}",
                    ).apply { isDaemon = true }
                },
                ThreadPoolExecutor.AbortPolicy(),
            ).also { lane ->
                sendLanes[stream] = lane
            }
        }

    private fun fail(error: Throwable) {
        if (closed.get() || !terminalFailure.compareAndSet(false, true)) return
        try {
            onFailure(error)
        } finally {
            close()
        }
    }

    private fun failAsync(error: Throwable) {
        if (closed.get() || !terminalFailure.compareAndSet(false, true)) return
        try {
            failureExecutor.execute {
                try {
                    onFailure(error)
                } finally {
                    close()
                }
            }
        } catch (_: RejectedExecutionException) {
            close()
        }
    }

    companion object {
        const val MAX_PENDING_SENDS = 256
    }
}
