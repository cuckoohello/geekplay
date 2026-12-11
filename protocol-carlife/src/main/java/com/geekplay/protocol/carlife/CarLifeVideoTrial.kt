package com.geekplay.protocol.carlife

import com.geekplay.media.VideoSmoothnessProbe

/** One explicitly requested CarLife runtime configuration, not a persisted preference. */
class CarLifeVideoTrial {
    val video = VideoSmoothnessProbe()
    @Volatile var connectionFailed = false
        internal set

    fun markConnectionFailed() {
        connectionFailed = true
    }
}
