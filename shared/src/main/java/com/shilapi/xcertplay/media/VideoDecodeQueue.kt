package com.shilapi.xcertplay.media

import android.view.Surface
import com.shilapi.xcertplay.airplay.VideoCodec
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal sealed interface VideoJob {
    data class Config(val codec: VideoCodec, val codecData: ByteArray) : VideoJob
    data class Frame(
        val nalus: ByteArray,
        val receivedNs: Long = System.nanoTime(),
        val senderNanos: Long = 0L,
        val arrivalNanos: Long = 0L,
    ) : VideoJob
    data class SurfaceChanged(val surface: Surface?) : VideoJob
    data class DetachSurface(val request: SurfaceDetachRequest) : VideoJob
    data object RefreshPicture : VideoJob
    data object Resync : VideoJob
}

/** Do not resume dependent pictures after losing a reference frame. */
internal class VideoReferenceChain {
    var needsKeyFrame = true
        private set
    fun reset() { needsKeyFrame = true }
    fun accepts(bytes: ByteArray, codec: VideoCodec): Boolean =
        !needsKeyFrame || MediaCodecSupport.isRandomAccess(bytes, codec)
    fun onQueued() { needsKeyFrame = false }
}

internal fun writeVideoAccessUnitChunk(
    source: ByteArray,
    sourceOffset: Int,
    target: ByteBuffer,
): Int {
    require(sourceOffset in 0..source.size) {
        "Invalid video access unit offset $sourceOffset for ${source.size} bytes"
    }
    val byteCount = minOf(source.size - sourceOffset, target.remaining())
    if (byteCount <= 0) return 0
    target.put(source, sourceOffset, byteCount)
    return byteCount
}

/** Limit latency and memory without ever dropping a reference frame silently. */
internal class VideoDecodeQueue(
    // Network and USB transports can deliver frames in bursts; age checks still bound latency.
    private val maxFrames: Int = 60,
    private val maxBytes: Int = 8 * 1024 * 1024,
) {
    private val lock = ReentrantLock()
    private val available = lock.newCondition()
    private val jobs = ArrayDeque<VideoJob>(maxFrames + 4)
    private var queuedFrames = 0
    private var queuedBytes = 0L

    init {
        require(maxFrames > 0) { "maxFrames must be positive" }
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    fun offer(job: VideoJob) = lock.withLock {
        if (job is VideoJob.Frame) {
            if (queuedFrames >= maxFrames || queuedBytes + job.nalus.size > maxBytes) {
                discardFramesLocked()
                enqueue(VideoJob.Resync)
            }
            // A single oversized frame is also a lost reference chain.
            if (job.nalus.size > maxBytes) {
                available.signal()
                return@withLock
            }
        }
        enqueue(job)
        available.signal()
    }

    fun discardFrames() = lock.withLock {
        discardFramesLocked()
    }

    fun drain(): List<VideoJob> = lock.withLock {
        ArrayList<VideoJob>(jobs).also {
            jobs.clear()
            queuedFrames = 0
            queuedBytes = 0
        }
    }

    fun poll(timeoutMillis: Long): VideoJob? {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        return lock.withLock {
            var remainingNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (jobs.isEmpty() && remainingNanos > 0) {
                remainingNanos = available.awaitNanos(remainingNanos)
            }
            val job = jobs.pollFirst() ?: return@withLock null
            if (job is VideoJob.Frame) {
                queuedFrames--
                queuedBytes -= job.nalus.size
            }
            job
        }
    }

    private fun enqueue(job: VideoJob) {
        jobs.addLast(job)
        if (job is VideoJob.Frame) {
            queuedFrames++
            queuedBytes += job.nalus.size
        }
    }

    private fun discardFramesLocked() {
        val iterator = jobs.iterator()
        while (iterator.hasNext()) {
            when (iterator.next()) {
                is VideoJob.Frame, VideoJob.Resync -> iterator.remove()
                else -> Unit
            }
        }
        queuedFrames = 0
        queuedBytes = 0
    }
}

/** Drain output while waiting for input: full output buffers can otherwise starve input forever. */
internal object VideoInputPump {
    inline fun acquire(
        running: () -> Boolean,
        drain: () -> Unit,
        dequeue: () -> Int,
        nanoTime: () -> Long = System::nanoTime,
        timeoutNs: Long = TimeUnit.MILLISECONDS.toNanos(500),
    ): Int {
        val start = nanoTime()
        while (running()) {
            drain()
            val index = dequeue()
            if (index >= 0) return index
            if (nanoTime() - start >= timeoutNs) break
        }
        return -1
    }
}
