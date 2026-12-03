package com.geekplay.protocol.carlife

import com.geekplay.media.ProjectionNowPlaying
import com.geekplay.media.ProjectionPlaybackStatus

/** Phone reports are the authority for both system media controls and steering-wheel toggles. */
internal class CarLifeMediaState(
    private val realtimeMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var songId: String? = null
    var nowPlaying = ProjectionNowPlaying()
        private set
    @Volatile var playing: Boolean? = null
        private set

    @Synchronized
    fun accept(frame: CarLifeFrame): Boolean {
        if (frame.channel == CarLifeChannel.COMMAND) {
            when (frame.serviceType) {
                CarLifeService.MEDIA_INFO -> {
                    val info = CarLifeProtoCodec.decodeMediaInfo(frame.payload)
                    val changedSong = songId != info.songId
                    songId = info.songId
                    nowPlaying = nowPlaying.copy(
                        title = info.song.ifBlank { info.source },
                        source = info.source,
                        artist = info.artist,
                        album = info.album,
                        artwork = info.artwork.takeIf { it.isNotEmpty() },
                        durationMillis = info.durationMillis.toLong(),
                        queueCount = info.playlistCount.toLong(),
                        elapsedMillis = if (changedSong) 0 else nowPlaying.currentPositionMillis(realtimeMillis()),
                        positionUpdateRealtimeMillis = realtimeMillis(),
                    )
                    return true
                }
                CarLifeService.MEDIA_PROGRESS -> {
                    nowPlaying = nowPlaying.copy(
                        elapsedMillis = CarLifeProtoCodec.decodeMediaProgress(frame.payload).toLong(),
                        positionUpdateRealtimeMillis = realtimeMillis(),
                    )
                    return true
                }
                CarLifeService.MODULE_STATUS -> {
                    val status = CarLifeProtoCodec.decodeModuleStatusList(frame.payload).statuses
                        .lastOrNull { it.moduleId == MUSIC_MODULE_ID } ?: return false
                    return when (status.statusId) {
                        0 -> updatePlayback(ProjectionPlaybackStatus.PAUSED)
                        1 -> updatePlayback(ProjectionPlaybackStatus.PLAYING)
                        else -> false
                    }
                }
            }
        }
        if (frame.channel == CarLifeChannel.MEDIA) {
            return when (frame.serviceType) {
                CarLifeService.MEDIA_PAUSE -> updatePlayback(ProjectionPlaybackStatus.PAUSED)
                CarLifeService.MEDIA_RESUME -> updatePlayback(ProjectionPlaybackStatus.PLAYING)
                CarLifeService.MEDIA_STOP -> updatePlayback(ProjectionPlaybackStatus.STOPPED)
                else -> false
            }
        }
        return false
    }

    private fun updatePlayback(status: ProjectionPlaybackStatus): Boolean {
        playing = status == ProjectionPlaybackStatus.PLAYING
        val now = realtimeMillis()
        nowPlaying = nowPlaying.copy(
            elapsedMillis = nowPlaying.currentPositionMillis(now),
            positionUpdateRealtimeMillis = now,
            status = status,
        )
        return true
    }

    private companion object { const val MUSIC_MODULE_ID = 3 }
}
