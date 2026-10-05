package com.shilapi.xcertplay.media

/** Android stream types exposed for navigation-audio routing. */
object NavigationAudioRoute {
    const val FIRST_SELECTABLE_STREAM_TYPE = AudioOutputRoute.FIRST_SELECTABLE_STREAM_TYPE
    const val LAST_SELECTABLE_STREAM_TYPE = AudioOutputRoute.LAST_SELECTABLE_STREAM_TYPE
    const val DEFAULT_STREAM_TYPE = AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE

    val selectableStreamTypes = AudioOutputRoute.selectableStreamTypes

    fun sanitize(streamType: Int): Int =
        AudioOutputRoute.sanitize(streamType, DEFAULT_STREAM_TYPE)
}
