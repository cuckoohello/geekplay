package com.geekplay.platform.android.audio

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.provider.Settings

/** Read-only Android media-route facts used to explain an otherwise healthy projection stream. */
class AndroidMediaMuteState(
    context: Context,
) {
    private val applicationContext = context.applicationContext
    private val audioManager =
        applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val handler = Handler(applicationContext.mainLooper)
    private var observer: ContentObserver? = null
    private var previousMuted = false

    fun isMuted(): Boolean =
        audioManager?.let { manager ->
            manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M &&
                manager.isStreamMute(AudioManager.STREAM_MUSIC)
        } ?: false

    fun observe(onChanged: () -> Unit) {
        if (observer != null) return
        previousMuted = isMuted()
        observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                val current = isMuted()
                if (current == previousMuted) return
                previousMuted = current
                onChanged()
            }
        }.also { systemSettingsObserver ->
            applicationContext.contentResolver.registerContentObserver(
                Settings.System.CONTENT_URI,
                true,
                systemSettingsObserver,
            )
        }
    }

    fun stopObserving() {
        observer?.let(applicationContext.contentResolver::unregisterContentObserver)
        observer = null
    }
}
