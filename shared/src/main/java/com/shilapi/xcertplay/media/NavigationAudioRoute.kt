package com.shilapi.xcertplay.media

/** Legacy Android stream types exposed by the E01 head unit for navigation routing. */
object NavigationAudioRoute {
    const val FIRST_SELECTABLE_STREAM_TYPE = 0
    const val LAST_SELECTABLE_STREAM_TYPE = 18
    const val STREAM_MUSIC = 3
    const val STREAM_ALARM = 4
    const val STREAM_NAVI_TTS = 10
    const val STREAM_NAVI_ALERT = 16
    const val DEFAULT_STREAM_TYPE = STREAM_NAVI_TTS

    val selectableStreamTypes = (FIRST_SELECTABLE_STREAM_TYPE..LAST_SELECTABLE_STREAM_TYPE).toList()

    fun sanitize(streamType: Int): Int =
        streamType.takeIf(selectableStreamTypes::contains) ?: DEFAULT_STREAM_TYPE

    fun legacyNavigationStreamType(selectedStreamType: Int): Int = sanitize(selectedStreamType)

    fun explicitNavigationStreamType(
        legacyRouting: Boolean,
        selectedStreamType: Int,
    ): Int? = if (legacyRouting) sanitize(selectedStreamType) else null

    fun focusStreamType(
        legacyRouting: Boolean,
        selectedStreamType: Int,
    ): Int = explicitNavigationStreamType(legacyRouting, selectedStreamType) ?: STREAM_MUSIC
}
