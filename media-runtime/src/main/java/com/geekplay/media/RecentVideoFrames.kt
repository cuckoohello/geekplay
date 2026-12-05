package com.geekplay.media

/** Bounded count of decoder outputs released for presentation, independent of debug overlays. */
internal class RecentVideoFrames {
    private val frames = LongArray(120)
    private var next = 0
    private var size = 0
    private var first = 0L

    @Synchronized
    fun record(timeNs: Long) {
        if (size == 0) first = timeNs
        frames[next] = timeNs
        next = (next + 1) % frames.size
        if (size < frames.size) size++
    }

    @Synchronized
    fun countInLastSecond(nowNs: Long): Int? {
        if (size == 0 || nowNs - first < 1_000_000_000L) return null
        return (0 until size).count { nowNs - frames[it] < 1_000_000_000L }
    }
}
