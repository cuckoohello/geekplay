package com.geekplay.media

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class ProjectionMediaSessionTest {
    @Test
    fun widgetAndMediaServiceObserversDoNotReplaceOrRemoveEachOther() {
        val context = RuntimeEnvironment.getApplication()
        val owner = Any()
        val widgetTitles = mutableListOf<String?>()
        val mediaTitles = mutableListOf<String?>()
        val widget = ProjectionMediaSessionBridge.observe { widgetTitles += it.nowPlaying?.title }
        val media = ProjectionMediaSessionBridge.observe { mediaTitles += it.nowPlaying?.title }
        try {
            ProjectionMediaSessionBridge.attach(context, owner, null)
            ProjectionMediaSessionBridge.publish(owner, ProjectionNowPlaying(title = "First"))
            assertEquals("First", widgetTitles.last())
            assertEquals("First", mediaTitles.last())
            media.close()
            ProjectionMediaSessionBridge.publish(owner, ProjectionNowPlaying(title = "Second"))
            assertEquals("Second", widgetTitles.last())
            assertEquals("First", mediaTitles.last())
            ProjectionMediaSessionBridge.publish(Any(), ProjectionNowPlaying(title = "Stale owner"))
            assertEquals("Second", widgetTitles.last())
            ProjectionMediaSessionBridge.detach(context, owner)
            assertNull(widgetTitles.last())
        } finally {
            widget.close()
            media.close()
            ProjectionMediaSessionBridge.detach(context, owner)
        }
    }

    @Test
    fun replacingProtocolRejectsOldMetadataCommandsAndCleanup() {
        val context = RuntimeEnvironment.getApplication()
        val carPlay = Any()
        val carLife = Any()
        val commands = mutableListOf<ProjectionMediaCommand>()
        try {
            ProjectionMediaSessionBridge.attach(context, carPlay) { error("Old protocol must not receive controls") }
            ProjectionMediaSessionBridge.attach(context, carLife) { commands += it; true }
            ProjectionMediaSessionBridge.publish(carLife, ProjectionNowPlaying(title = "CarLife song"))
            ProjectionMediaSessionBridge.setControlsAvailable(carLife, true)
            ProjectionMediaSessionBridge.publish(carPlay, ProjectionNowPlaying(title = "Stale song"))
            ProjectionMediaSessionBridge.detach(context, carPlay)
            assertEquals("CarLife song", ProjectionMediaSessionBridge.snapshot().nowPlaying?.title)
            assertTrue(ProjectionMediaSessionBridge.send(ProjectionMediaCommand.PAUSE))
            assertEquals(listOf(ProjectionMediaCommand.PAUSE), commands)
            ProjectionMediaSessionBridge.detach(context, carLife)
            assertNull(ProjectionMediaSessionBridge.snapshot().nowPlaying)
            assertFalse(ProjectionMediaSessionBridge.send(ProjectionMediaCommand.PLAY))
        } finally { ProjectionMediaSessionBridge.detach(context, carLife) }
    }

    @Test
    @OptIn(markerClass = [UnstableApi::class])
    fun androidPlayerShowsMetadataAndWaitsForPhoneStateAfterControl() {
        val commands = mutableListOf<ProjectionMediaCommand>()
        val player = ProjectionRemotePlayer(Looper.getMainLooper()) { commands += it; true }
        val info = ProjectionNowPlaying(title = "Track", artist = "Artist", album = "Album",
            durationMillis = 180_000, elapsedMillis = 45_000, status = ProjectionPlaybackStatus.PAUSED)
        try {
            player.update(ProjectionMediaSnapshot(info, controlsAvailable = true))
            assertEquals("Track", player.mediaMetadata.title)
            assertEquals("Artist", player.mediaMetadata.artist)
            assertEquals(45_000L, player.currentPosition)
            player.play()
            assertEquals(listOf(ProjectionMediaCommand.PLAY), commands)
            assertFalse(player.playWhenReady)
            player.update(ProjectionMediaSnapshot(info.copy(status = ProjectionPlaybackStatus.PLAYING), true))
            assertTrue(player.playWhenReady)
            player.pause()
            player.seekToNextMediaItem()
            player.seekToPreviousMediaItem()
            assertEquals(listOf(ProjectionMediaCommand.PLAY, ProjectionMediaCommand.PAUSE,
                ProjectionMediaCommand.NEXT, ProjectionMediaCommand.PREVIOUS), commands)
        } finally { player.release() }
    }
}
