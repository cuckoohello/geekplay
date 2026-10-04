package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.shilapi.xcertplay.iap2.message.Iap2PlaybackStatus
import com.shilapi.xcertplay.media.CarPlayNowPlayingSnapshot

internal object CarPlayMediaSessionState {
    val actions: Long =
        PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_REWIND

    fun metadata(
        snapshot: CarPlayNowPlayingSnapshot,
        artwork: Bitmap?,
    ): MediaMetadata? {
        val state = snapshot.state ?: return null
        return MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.title ?: state.appName)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, state.album)
            .apply {
                state.durationMillis?.let {
                    putLong(MediaMetadata.METADATA_KEY_DURATION, it)
                }
                state.queueIndex?.let {
                    putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER, it + 1)
                }
                state.queueCount?.let {
                    putLong(MediaMetadata.METADATA_KEY_NUM_TRACKS, it)
                }
                artwork?.let {
                    putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
                    putBitmap(MediaMetadata.METADATA_KEY_ART, it)
                }
            }
            .build()
    }

    fun playbackState(snapshot: CarPlayNowPlayingSnapshot): PlaybackState {
        val state = snapshot.state
        val playbackState = when (state?.status) {
            null -> PlaybackState.STATE_PLAYING
            Iap2PlaybackStatus.STOPPED -> PlaybackState.STATE_STOPPED
            Iap2PlaybackStatus.PLAYING -> PlaybackState.STATE_PLAYING
            Iap2PlaybackStatus.PAUSED -> PlaybackState.STATE_PAUSED
            Iap2PlaybackStatus.SEEKING_FORWARD -> PlaybackState.STATE_FAST_FORWARDING
            Iap2PlaybackStatus.SEEKING_BACKWARD -> PlaybackState.STATE_REWINDING
            Iap2PlaybackStatus.UNKNOWN -> PlaybackState.STATE_NONE
        }
        val position = state?.elapsedMillis ?: PlaybackState.PLAYBACK_POSITION_UNKNOWN
        val speed = when (state?.status) {
            null, Iap2PlaybackStatus.PLAYING, Iap2PlaybackStatus.SEEKING_FORWARD -> 1f
            Iap2PlaybackStatus.SEEKING_BACKWARD -> -1f
            else -> 0f
        }
        return PlaybackState.Builder()
            .setActions(actions)
            .apply {
                val updateTime = state?.positionUpdateRealtimeMillis ?: 0
                if (updateTime > 0) {
                    setState(playbackState, position, speed, updateTime)
                } else {
                    setState(playbackState, position, speed)
                }
            }
            .build()
    }

    fun decodeArtwork(
        encoded: ByteArray,
        maximumDimensionPixels: Int = 1_024,
    ): Bitmap? {
        if (encoded.isEmpty() || maximumDimensionPixels <= 0) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (
            bounds.outWidth / sampleSize > maximumDimensionPixels ||
            bounds.outHeight / sampleSize > maximumDimensionPixels
        ) {
            sampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(
            encoded,
            0,
            encoded.size,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        )
    }
}
