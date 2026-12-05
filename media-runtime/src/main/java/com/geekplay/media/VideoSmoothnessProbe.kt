package com.geekplay.media

/** Counters for one explicitly requested video test. Never retains picture data. */
class VideoSmoothnessProbe {
    @Volatile var active = true
        private set
    @Volatile var codec: VideoCodec? = null
        internal set
    @Volatile var firstOutput = false
        private set
    @Volatile var decoderFailure: VideoDecoderFailure? = null
        internal set

    private var startNs = 0L
    private var inputNs = 0L
    private var outputNs = 0L
    private var inputFrames = 0
    private var outputFrames = 0
    private var longestInputGapNs = 0L
    private var outputStalls = 0

    @Synchronized
    fun begin(nowNs: Long) {
        startNs = nowNs
        inputNs = 0L
        outputNs = 0L
        inputFrames = 0
        outputFrames = 0
        longestInputGapNs = 0L
        outputStalls = 0
    }

    @Synchronized
    internal fun input(nowNs: Long) {
        if (!active || startNs == 0L || nowNs < startNs) return
        inputFrames++
        if (inputNs != 0L) longestInputGapNs = maxOf(longestInputGapNs, nowNs - inputNs)
        inputNs = nowNs
    }

    @Synchronized
    internal fun output(nowNs: Long) {
        if (!active) return
        firstOutput = true
        if (startNs == 0L || nowNs < startNs) return
        outputFrames++
        if (outputNs != 0L && nowNs - outputNs > STALL_NS) outputStalls++
        outputNs = nowNs
    }

    @Synchronized
    fun snapshot(nowNs: Long) = VideoSmoothnessSample(
        durationNs = (nowNs - startNs).coerceAtLeast(0L),
        inputFrames = inputFrames,
        outputFrames = outputFrames,
        longestInputGapNs = maxOf(longestInputGapNs, if (inputNs != 0L) nowNs - inputNs else nowNs - startNs),
        outputStalls = outputStalls + if (outputNs != 0L && nowNs - outputNs > STALL_NS) 1 else 0,
    )

    fun stop() { active = false }

    private companion object { const val STALL_NS = 100_000_000L }
}

data class VideoSmoothnessSample(
    val durationNs: Long,
    val inputFrames: Int,
    val outputFrames: Int,
    val longestInputGapNs: Long,
    val outputStalls: Int,
)
