package com.geekplay.media

/**
 * Bounded interval diagnostics for the final PCM-to-AudioTrack handoff.
 *
 * One audio renderer thread owns an instance, so no synchronization is needed. The class contains
 * no Android dependencies, which keeps diagnostic accounting independently testable and out of the
 * playback policy.
 */
internal class AudioOutputWriteStats(
    startNs: Long,
    private val intervalNs: Long = DEFAULT_INTERVAL_NS,
) {
    private var intervalStartNs = startNs
    private var calls = 0
    private var requestedBytes = 0L
    private var writtenBytes = 0L
    private var shortWrites = 0
    private var zeroWrites = 0
    private var errorWrites = 0
    private var totalWriteNs = 0L
    private var maximumWriteNs = 0L
    private var latestQueuedBytes = 0L
    private var maximumQueuedBytes = 0L

    init {
        require(startNs >= 0L)
        require(intervalNs > 0L)
    }

    fun record(
        nowNs: Long,
        requestedBytes: Int,
        resultBytes: Int,
        elapsedNs: Long,
        queuedBytes: Long,
    ): AudioOutputWriteSnapshot? {
        require(nowNs >= intervalStartNs)
        require(requestedBytes >= 0)
        require(elapsedNs >= 0L)
        require(queuedBytes >= 0L)

        calls++
        this.requestedBytes += requestedBytes
        totalWriteNs += elapsedNs
        maximumWriteNs = maxOf(maximumWriteNs, elapsedNs)
        latestQueuedBytes = queuedBytes
        maximumQueuedBytes = maxOf(maximumQueuedBytes, queuedBytes)
        when {
            resultBytes < 0 -> errorWrites++
            resultBytes == 0 -> zeroWrites++
            else -> {
                writtenBytes += resultBytes
                if (resultBytes < requestedBytes) shortWrites++
            }
        }

        if (nowNs - intervalStartNs < intervalNs) return null
        return snapshot(nowNs).also {
            intervalStartNs = nowNs
            resetCounters()
        }
    }

    private fun snapshot(nowNs: Long): AudioOutputWriteSnapshot =
        AudioOutputWriteSnapshot(
            elapsedNs = nowNs - intervalStartNs,
            calls = calls,
            requestedBytes = requestedBytes,
            writtenBytes = writtenBytes,
            shortWrites = shortWrites,
            zeroWrites = zeroWrites,
            errorWrites = errorWrites,
            totalWriteNs = totalWriteNs,
            maximumWriteNs = maximumWriteNs,
            latestQueuedBytes = latestQueuedBytes,
            maximumQueuedBytes = maximumQueuedBytes,
        )

    private fun resetCounters() {
        calls = 0
        requestedBytes = 0L
        writtenBytes = 0L
        shortWrites = 0
        zeroWrites = 0
        errorWrites = 0
        totalWriteNs = 0L
        maximumWriteNs = 0L
        latestQueuedBytes = 0L
        maximumQueuedBytes = 0L
    }

    private companion object {
        const val DEFAULT_INTERVAL_NS = 30_000_000_000L
    }
}

internal data class AudioOutputWriteSnapshot(
    val elapsedNs: Long,
    val calls: Int,
    val requestedBytes: Long,
    val writtenBytes: Long,
    val shortWrites: Int,
    val zeroWrites: Int,
    val errorWrites: Int,
    val totalWriteNs: Long,
    val maximumWriteNs: Long,
    val latestQueuedBytes: Long,
    val maximumQueuedBytes: Long,
) {
    val averageWriteUs: Long
        get() = if (calls == 0) 0L else totalWriteNs / calls / 1_000L

    val maximumWriteUs: Long
        get() = maximumWriteNs / 1_000L
}
