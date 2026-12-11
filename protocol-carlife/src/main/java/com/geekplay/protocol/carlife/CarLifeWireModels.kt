package com.geekplay.protocol.carlife

internal data class CarLifeAudioConfig(
    val sampleRate: Int,
    val channelConfig: Int,
    val sampleFormat: Int,
)

internal object CarLifeTouchActionCode {
    const val DOWN = 0
    const val UP = 1
    const val MOVE = 2
    const val POINTER_DOWN = 5
    const val POINTER_UP = 6
    const val POINTER_INDEX_SHIFT = 8
}

internal object CarLifeHardKeyCode {
    const val PHONE_CALL = 2
    const val PHONE_END = 3
    const val BACK = 14
    const val PREVIOUS_TRACK = 15
    const val NEXT_TRACK = 16
    const val MEDIA_START = 31
    const val MEDIA_STOP = 32
    const val VOICE_START = 33
    const val VOICE_STOP = 34
}
