package com.shilapi.xcertplay.media

/** Android stream types exposed for navigation-audio routing. */
object NavigationAudioRoute {
    const val FIRST_SELECTABLE_STREAM_TYPE = AudioOutputRoute.FIRST_SELECTABLE_STREAM_TYPE
    const val LAST_SELECTABLE_STREAM_TYPE = AudioOutputRoute.LAST_SELECTABLE_STREAM_TYPE
    const val STREAM_MUSIC = 3
    const val STREAM_ALARM = 4
    const val STREAM_NAVIGATION_TURN_HINT = STREAM_ALARM
    const val STREAM_NAVI_TTS = 10
    const val STREAM_NAVI_ALERT = 16
    const val DEFAULT_STREAM_TYPE = AudioOutputRoute.DEFAULT_NAVIGATION_STREAM_TYPE

    val selectableStreamTypes = AudioOutputRoute.selectableStreamTypes

    fun sanitize(streamType: Int): Int =
        AudioOutputRoute.sanitize(streamType, DEFAULT_STREAM_TYPE)

    fun legacyNavigationStreamType(selectedStreamType: Int): Int = sanitize(selectedStreamType)
}
