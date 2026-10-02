package com.shilapi.xcertplay.media

/** Android legacy stream types exposed for each CarPlay audio category. */
object AudioOutputRoute {
    const val FIRST_SELECTABLE_STREAM_TYPE = 0
    const val LAST_SELECTABLE_STREAM_TYPE = 18

    const val DEFAULT_MEDIA_STREAM_TYPE = 3
    const val DEFAULT_PHONE_STREAM_TYPE = 6
    const val DEFAULT_ASSISTANT_STREAM_TYPE = 9
    const val DEFAULT_NAVIGATION_STREAM_TYPE = 10

    val selectableStreamTypes =
        (FIRST_SELECTABLE_STREAM_TYPE..LAST_SELECTABLE_STREAM_TYPE).toList()

    fun sanitize(streamType: Int, defaultStreamType: Int): Int {
        require(defaultStreamType in selectableStreamTypes)
        return streamType.takeIf(selectableStreamTypes::contains) ?: defaultStreamType
    }
}

internal fun audioOutputStreamType(
    channel: AudioChannel,
    mediaStreamType: Int,
    phoneStreamType: Int,
    assistantStreamType: Int,
    navigationStreamType: Int,
): Int = when (channel) {
    AudioChannel.MEDIA -> mediaStreamType
    AudioChannel.PHONE -> phoneStreamType
    AudioChannel.ASSISTANT -> assistantStreamType
    AudioChannel.NAVIGATION -> navigationStreamType
}
