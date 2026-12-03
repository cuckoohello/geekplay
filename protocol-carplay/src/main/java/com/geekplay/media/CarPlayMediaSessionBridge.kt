package com.geekplay.media

import android.content.Context
import com.geekplay.iap2.message.Iap2MediaRemoteCommand
import com.geekplay.iap2.message.Iap2NowPlayingState
import com.geekplay.iap2.message.Iap2PlaybackStatus

internal data class CarPlayMediaSnapshot(
    val nowPlaying: Iap2NowPlayingState? = null,
    val controlsAvailable: Boolean = false,
    val artwork: CarPlayArtwork? = null,
)

internal class CarPlayArtwork(
    val fileTransferId: Int,
    val data: ByteArray,
)

/** Process-local seam between the iAP2 owner and the lifecycle-owned Media3 service. */
internal object CarPlayMediaSessionBridge {
    private var owner: Any? = null
    private var commandSink: ((Iap2MediaRemoteCommand) -> Boolean)? = null
    private var snapshot = CarPlayMediaSnapshot()
    private var cachedArtwork: CarPlayArtwork? = null

    @Synchronized
    fun attach(
        context: Context,
        owner: Any,
        commandSink: ((Iap2MediaRemoteCommand) -> Boolean)?,
    ) {
        synchronized(this) {
            this.owner = owner
            this.commandSink = commandSink
            snapshot = CarPlayMediaSnapshot()
            cachedArtwork = null
        }
        ProjectionMediaSessionBridge.attach(context, owner, commandSink?.let { sink ->
            { command -> sink(when (command) {
                ProjectionMediaCommand.PLAY -> Iap2MediaRemoteCommand.PLAY
                ProjectionMediaCommand.PAUSE -> Iap2MediaRemoteCommand.PAUSE
                ProjectionMediaCommand.NEXT -> Iap2MediaRemoteCommand.NEXT
                ProjectionMediaCommand.PREVIOUS -> Iap2MediaRemoteCommand.PREVIOUS
            }) }
        })
    }

    @Synchronized
    fun detach(context: Context, owner: Any) {
        synchronized(this) {
            if (this.owner !== owner) return
            this.owner = null
            commandSink = null
            snapshot = CarPlayMediaSnapshot()
            cachedArtwork = null
        }
        ProjectionMediaSessionBridge.detach(context, owner)
    }

    fun publish(owner: Any, nowPlaying: Iap2NowPlayingState) = update(owner) {
        if (it.nowPlaying?.artworkFileTransferId != nowPlaying.artworkFileTransferId) {
            cachedArtwork = null
        }
        it.copy(
            nowPlaying = nowPlaying,
            artwork = cachedArtwork?.takeIf {
                artwork -> artwork.fileTransferId == nowPlaying.artworkFileTransferId
            },
        )
    }

    fun publishArtwork(owner: Any, fileTransferId: Int, data: ByteArray) = update(owner) {
        if (it.nowPlaying?.artworkFileTransferId != fileTransferId ||
            cachedArtwork?.fileTransferId == fileTransferId
        ) {
            return@update it
        }
        val artwork = CarPlayArtwork(fileTransferId, data)
        cachedArtwork = artwork
        it.copy(artwork = artwork)
    }

    fun hasArtwork(owner: Any, fileTransferId: Int): Boolean = synchronized(this) {
        this.owner === owner &&
            snapshot.nowPlaying?.artworkFileTransferId == fileTransferId &&
            cachedArtwork?.fileTransferId == fileTransferId
    }

    fun setControlsAvailable(owner: Any, available: Boolean) = update(owner) {
        it.copy(controlsAvailable = available && commandSink != null)
    }

    @Synchronized
    private fun update(owner: Any, transform: (CarPlayMediaSnapshot) -> CarPlayMediaSnapshot) {
        val update = synchronized(this) {
            if (this.owner !== owner) return
            val next = transform(snapshot)
            if (next == snapshot) return
            snapshot = next
            next
        }
        ProjectionMediaSessionBridge.publish(owner, update.nowPlaying?.let { state ->
            ProjectionNowPlaying(
                title = state.title ?: state.appName,
                artist = state.artist,
                album = state.album,
                source = state.appName,
                durationMillis = state.durationMillis,
                queueIndex = state.queueIndex,
                queueCount = state.queueCount,
                artwork = update.artwork?.data,
                status = when (state.status) {
                    Iap2PlaybackStatus.STOPPED -> ProjectionPlaybackStatus.STOPPED
                    Iap2PlaybackStatus.PAUSED -> ProjectionPlaybackStatus.PAUSED
                    Iap2PlaybackStatus.PLAYING -> ProjectionPlaybackStatus.PLAYING
                    Iap2PlaybackStatus.SEEKING_FORWARD -> ProjectionPlaybackStatus.SEEKING_FORWARD
                    Iap2PlaybackStatus.SEEKING_BACKWARD -> ProjectionPlaybackStatus.SEEKING_BACKWARD
                    Iap2PlaybackStatus.UNKNOWN -> ProjectionPlaybackStatus.PAUSED
                },
                elapsedMillis = state.elapsedMillis,
                positionUpdateRealtimeMillis = state.positionUpdateRealtimeMillis,
            )
        })
        ProjectionMediaSessionBridge.setControlsAvailable(owner, update.controlsAvailable)
    }
}
