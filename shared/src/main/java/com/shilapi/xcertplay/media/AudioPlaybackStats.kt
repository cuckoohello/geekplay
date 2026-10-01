package com.shilapi.xcertplay.media

/** Unsigned AudioTrack counters can wrap; small vendor regressions must not invent a wrap. */
internal class PlaybackHeadPosition {
    private var previous = 0L
    private var wraps = 0L
    private var highest = 0L

    fun update(value: Long): Long {
        val raw = value and 0xffff_ffffL
        if (raw < previous && previous - raw > 0x8000_0000L) wraps++
        previous = raw
        highest = maxOf(highest, wraps * 0x1_0000_0000L + raw)
        return highest
    }
}

/** Five-second playback timeline, driven by receive and audio worker threads. */
internal class AudioPlaybackStats(private val nowNs: () -> Long = System::nanoTime) {
    private var windowStart = nowNs()
    private var lastArrival: Long? = null
    private var maxGapNs = 0L
    private var received = 0
    private var dropped = 0
    private var bytesWritten = 0L
    private var maxWriteNs = 0L
    private var errors = 0
    private var lastError: Int? = null
    private var zeroWrites = 0
    private var partialWrites = 0

    @Synchronized fun received(accepted: Boolean) {
        val now = nowNs()
        lastArrival?.let { maxGapNs = maxOf(maxGapNs, now - it) }
        lastArrival = now
        received++
        if (!accepted) dropped++
    }

    @Synchronized fun written(requested: Int, actual: Int, elapsedNs: Long) {
        maxWriteNs = maxOf(maxWriteNs, elapsedNs)
        when {
            actual < 0 -> { errors++; lastError = actual }
            actual == 0 -> zeroWrites++
            else -> {
                bytesWritten += actual
                if (actual < requested) partialWrites++
            }
        }
    }

    @Synchronized fun summary(force: Boolean = false): String? {
        val now = nowNs()
        if (!force && now - windowStart < 5_000_000_000L) return null
        val line = "rx=$received dropped=$dropped maxGapMs=${maxGapNs / 1_000_000} " +
            "sinceRxMs=${lastArrival?.let { (now - it) / 1_000_000 } ?: -1} " +
            "writtenBytes=$bytesWritten maxWriteMs=${maxWriteNs / 1_000_000} " +
            "writeErrors=$errors lastWriteError=${lastError ?: "none"} " +
            "zeroWrites=$zeroWrites partialWrites=$partialWrites ended=$force"
        windowStart = now
        received = 0
        dropped = 0
        bytesWritten = 0
        maxGapNs = 0
        maxWriteNs = 0
        errors = 0
        lastError = null
        zeroWrites = 0
        partialWrites = 0
        return line
    }
}
