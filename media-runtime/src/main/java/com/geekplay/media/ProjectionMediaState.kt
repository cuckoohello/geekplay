package com.geekplay.media

enum class ProjectionMediaCommand { PLAY, PAUSE, NEXT, PREVIOUS }

enum class ProjectionPlaybackStatus { STOPPED, PAUSED, PLAYING, SEEKING_FORWARD, SEEKING_BACKWARD }

data class ProjectionNowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val source: String? = null,
    val durationMillis: Long? = null,
    val queueIndex: Long? = null,
    val queueCount: Long? = null,
    val artwork: ByteArray? = null,
    val status: ProjectionPlaybackStatus = ProjectionPlaybackStatus.STOPPED,
    val elapsedMillis: Long = 0,
    val positionUpdateRealtimeMillis: Long = 0,
) {
    fun currentPositionMillis(nowRealtimeMillis: Long): Long {
        val position = if (status == ProjectionPlaybackStatus.PLAYING && positionUpdateRealtimeMillis > 0) {
            elapsedMillis + (nowRealtimeMillis - positionUpdateRealtimeMillis).coerceAtLeast(0)
        } else elapsedMillis
        return durationMillis?.let { position.coerceAtMost(it) } ?: position
    }
}
