package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.shilapi.xcertplay.iap2.message.Iap2NowPlayingState
import com.shilapi.xcertplay.iap2.message.Iap2PlaybackStatus
import com.shilapi.xcertplay.media.CarPlayArtwork
import com.shilapi.xcertplay.media.CarPlayNowPlayingSnapshot
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayMediaSessionStateTest {
    @Test
    fun metadataMapsNowPlayingFieldsAndMatchingArtwork() {
        val artwork = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        val snapshot = CarPlayNowPlayingSnapshot(
            state = Iap2NowPlayingState(
                title = "Track",
                durationMillis = 180_000,
                album = "Album",
                artist = "Artist",
                queueIndex = 2,
                queueCount = 10,
                appName = "Music",
                artworkFileTransferId = 7,
            ),
            artwork = CarPlayArtwork(7, byteArrayOf(1)),
        )

        val metadata = requireNotNull(CarPlayMediaSessionState.metadata(snapshot, artwork))

        assertEquals("Track", metadata.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Artist", metadata.getString(MediaMetadata.METADATA_KEY_ARTIST))
        assertEquals("Album", metadata.getString(MediaMetadata.METADATA_KEY_ALBUM))
        assertEquals(180_000, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION))
        assertEquals(3, metadata.getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER))
        assertEquals(10, metadata.getLong(MediaMetadata.METADATA_KEY_NUM_TRACKS))
        assertEquals(artwork, metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART))
    }

    @Test
    fun playbackStateMapsStatusPositionSpeedAndUpdateClock() {
        val playing = CarPlayMediaSessionState.playbackState(
            CarPlayNowPlayingSnapshot(
                state = Iap2NowPlayingState(
                    status = Iap2PlaybackStatus.PLAYING,
                    elapsedMillis = 12_000,
                    positionUpdateRealtimeMillis = 4_000,
                ),
            ),
        )
        val paused = CarPlayMediaSessionState.playbackState(
            CarPlayNowPlayingSnapshot(
                state = Iap2NowPlayingState(
                    status = Iap2PlaybackStatus.PAUSED,
                    elapsedMillis = 15_000,
                ),
            ),
        )

        assertEquals(PlaybackState.STATE_PLAYING, playing.state)
        assertEquals(12_000, playing.position)
        assertEquals(1f, playing.playbackSpeed)
        assertEquals(4_000, playing.lastPositionUpdateTime)
        assertEquals(PlaybackState.STATE_PAUSED, paused.state)
        assertEquals(15_000, paused.position)
        assertEquals(0f, paused.playbackSpeed)
        assertTrue(playing.actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
        assertTrue(playing.actions and PlaybackState.ACTION_PLAY_PAUSE != 0L)
    }

    @Test
    fun missingStateKeepsMediaButtonsRoutableWithoutPublishingMetadata() {
        val snapshot = CarPlayNowPlayingSnapshot()

        assertNull(CarPlayMediaSessionState.metadata(snapshot, null))
        assertEquals(
            PlaybackState.STATE_PLAYING,
            CarPlayMediaSessionState.playbackState(snapshot).state,
        )
    }

    @Test
    fun artworkDecodeHandlesInvalidBytesAndBoundsLargeImages() {
        assertNull(CarPlayMediaSessionState.decodeArtwork(byteArrayOf()))
        CarPlayMediaSessionState.decodeArtwork(byteArrayOf(1, 2, 3))
        val original = Bitmap.createBitmap(2_048, 1_024, Bitmap.Config.ARGB_8888)
        val encoded = ByteArrayOutputStream().use { output ->
            assertTrue(original.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        }

        val decoded = requireNotNull(CarPlayMediaSessionState.decodeArtwork(encoded, 512))

        assertTrue(decoded.width <= 512)
        assertTrue(decoded.height <= 512)
    }
}
