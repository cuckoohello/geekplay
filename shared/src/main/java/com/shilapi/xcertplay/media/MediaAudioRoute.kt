package com.shilapi.xcertplay.media

/** Zero selects Android usage routing; 1–10 select a standard legacy output stream. */
object MediaAudioRoute {
    const val AUTOMATIC = 0
    val selectableChannels = (0..10).toList()

    fun sanitize(channel: Int): Int = channel.takeIf { it in 0..10 } ?: AUTOMATIC
}
