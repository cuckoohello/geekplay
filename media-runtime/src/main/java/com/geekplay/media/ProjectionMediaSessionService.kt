package com.geekplay.media

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.Closeable


data class ProjectionMediaSnapshot(
    val nowPlaying: ProjectionNowPlaying? = null,
    val controlsAvailable: Boolean = false,
)

/** The active protocol owns metadata and commands; this bridge owns their Android presentation. */
object ProjectionMediaSessionBridge {
    private var owner: Any? = null
    private var commandSink: ((ProjectionMediaCommand) -> Boolean)? = null
    private var current = ProjectionMediaSnapshot()
    private val observers = linkedSetOf<(ProjectionMediaSnapshot) -> Unit>()

    @Synchronized
    fun attach(context: Context, owner: Any, commandSink: ((ProjectionMediaCommand) -> Boolean)?) {
        this.owner = owner
        this.commandSink = commandSink
        current = ProjectionMediaSnapshot()
        publishSnapshot()
        context.applicationContext.startService(Intent(context, ProjectionMediaSessionService::class.java))
    }

    @Synchronized
    fun detach(context: Context, owner: Any) {
        if (this.owner !== owner) return
        this.owner = null
        commandSink = null
        current = ProjectionMediaSnapshot()
        publishSnapshot()
        context.applicationContext.stopService(Intent(context, ProjectionMediaSessionService::class.java))
    }

    @Synchronized
    fun publish(owner: Any, nowPlaying: ProjectionNowPlaying?) {
        if (this.owner !== owner) return
        current = current.copy(nowPlaying = nowPlaying)
        publishSnapshot()
    }

    @Synchronized
    fun setControlsAvailable(owner: Any, available: Boolean) {
        if (this.owner !== owner) return
        current = current.copy(controlsAvailable = available && commandSink != null)
        publishSnapshot()
    }

    @Synchronized
    fun snapshot(): ProjectionMediaSnapshot = current

    @Synchronized
    fun observe(observer: (ProjectionMediaSnapshot) -> Unit): Closeable {
        observers += observer
        observer(current)
        return Closeable { synchronized(this) { observers -= observer } }
    }

    private fun publishSnapshot() {
        val snapshot = current
        observers.toList().forEach { it(snapshot) }
    }

    fun send(command: ProjectionMediaCommand): Boolean {
        val sink = synchronized(this) { commandSink.takeIf { current.controlsAvailable } }
        // Protocol owners validate their own lifetime; do not hold this monitor across their code.
        return sink?.invoke(command) == true
    }
}

@OptIn(markerClass = [UnstableApi::class])
class ProjectionMediaSessionService : MediaSessionService() {
    private lateinit var player: ProjectionRemotePlayer
    private lateinit var session: MediaSession
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaObservation: Closeable? = null

    override fun onCreate() {
        super.onCreate()
        player = ProjectionRemotePlayer(Looper.getMainLooper(), ProjectionMediaSessionBridge::send)
        session = MediaSession.Builder(this, player).build()
        addSession(session)
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_ALWAYS)
        mediaObservation = ProjectionMediaSessionBridge.observe { _ ->
            mainHandler.post { player.update(ProjectionMediaSessionBridge.snapshot()) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        mediaObservation?.close()
        mediaObservation = null
        mainHandler.removeCallbacksAndMessages(null)
        player.release()
        session.release()
        super.onDestroy()
    }
}

@OptIn(markerClass = [UnstableApi::class])
internal class ProjectionRemotePlayer(
    looper: Looper,
    private val send: (ProjectionMediaCommand) -> Boolean,
) : SimpleBasePlayer(looper) {
    private data class MetadataKey(
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMillis: Long?,
        val queueIndex: Long?,
        val queueCount: Long?,
        val artwork: ByteArray?,
    )

    private var snapshot = ProjectionMediaSnapshot()
    private var metadataKey: MetadataKey? = null
    private var playlist: List<MediaItemData>? = null

    fun update(snapshot: ProjectionMediaSnapshot) {
        verifyApplicationThread()
        if (snapshot == this.snapshot) return
        this.snapshot = snapshot
        if (snapshot.nowPlaying == null) {
            metadataKey = null
            playlist = null
        }
        invalidateState()
    }

    override fun getState(): State {
        val nowPlaying = snapshot.nowPlaying
        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_GET_AUDIO_ATTRIBUTES,
                Player.COMMAND_GET_VOLUME,
                Player.COMMAND_GET_DEVICE_VOLUME,
                Player.COMMAND_GET_TEXT,
                Player.COMMAND_GET_TRACKS,
            )
            .addIf(Player.COMMAND_PLAY_PAUSE, snapshot.controlsAvailable)
            .addIf(Player.COMMAND_SEEK_TO_NEXT, snapshot.controlsAvailable)
            .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, snapshot.controlsAvailable)
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS, snapshot.controlsAvailable)
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, snapshot.controlsAvailable)
            .build()
        val state = State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(
                nowPlaying?.status.isPlaybackActive(),
                Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE,
            )
            .setPlaybackState(
                if (nowPlaying == null || nowPlaying.status == ProjectionPlaybackStatus.STOPPED) {
                    Player.STATE_IDLE
                } else {
                    Player.STATE_READY
                },
            )
        if (nowPlaying != null) {
            // Internal sentinels keep standard previous/next commands callable around the current item.
            state.setPlaylist(playlist(nowPlaying, nowPlaying.artwork))
                .setCurrentMediaItemIndex(1)
                .setContentPositionMs(
                    PositionSupplier.getExtrapolating(
                        nowPlaying.currentPositionMillis(System.nanoTime() / 1_000_000L),
                        if (nowPlaying.status == ProjectionPlaybackStatus.PLAYING) 1f else 0f,
                    ),
                )
        }
        return state.build()
    }

    override fun getPlaceholderState(suggestedPlaceholderState: State): State = state

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady != snapshot.nowPlaying?.status.isPlaybackActive()) {
            send(if (playWhenReady) ProjectionMediaCommand.PLAY else ProjectionMediaCommand.PAUSE)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            -> send(ProjectionMediaCommand.NEXT)

            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            -> send(ProjectionMediaCommand.PREVIOUS)
        }
        return Futures.immediateVoidFuture()
    }

    private fun playlist(
        nowPlaying: ProjectionNowPlaying,
        artwork: ByteArray?,
    ): List<MediaItemData> {
        val nextKey = MetadataKey(
            title = nowPlaying.title ?: nowPlaying.source,
            artist = nowPlaying.artist,
            album = nowPlaying.album,
            durationMillis = nowPlaying.durationMillis,
            queueIndex = nowPlaying.queueIndex,
            queueCount = nowPlaying.queueCount,
            artwork = artwork,
        )
        playlist?.takeIf { metadataKey == nextKey }?.let { return it }

        val metadata = nowPlaying.toMediaMetadata(artwork)
        val mediaItem = MediaItem.Builder()
            .setMediaId(MEDIA_ID)
            .setMediaMetadata(metadata)
            .build()
        val itemData = MediaItemData.Builder(MEDIA_ID)
            .setMediaItem(mediaItem)
            .setMediaMetadata(metadata)
            .setDurationUs(nowPlaying.durationMillis?.times(1_000) ?: C.TIME_UNSET)
            .build()
        return listOf(
            itemData.buildUpon().setUid(PREVIOUS_UID).build(),
            itemData,
            itemData.buildUpon().setUid(NEXT_UID).build(),
        ).also {
            metadataKey = nextKey
            playlist = it
        }
    }

    private fun ProjectionNowPlaying.toMediaMetadata(artwork: ByteArray?): MediaMetadata =
        MediaMetadata.Builder()
            .setTitle(title ?: source)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setDurationMs(durationMillis)
            .setTrackNumber(queueIndex?.let { (it + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() })
            .setTotalTrackCount(queueCount?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt())
            .setIsPlayable(true)
            .apply {
                if (artwork != null && artwork.isNotEmpty()) {
                    setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }
            }
            .build()

    private fun ProjectionPlaybackStatus?.isPlaybackActive(): Boolean =
        this == ProjectionPlaybackStatus.PLAYING || this == ProjectionPlaybackStatus.SEEKING_FORWARD ||
            this == ProjectionPlaybackStatus.SEEKING_BACKWARD

    private companion object {
        const val MEDIA_ID = "projection-now-playing"
        const val PREVIOUS_UID = "projection-previous"
        const val NEXT_UID = "projection-next"
    }
}
