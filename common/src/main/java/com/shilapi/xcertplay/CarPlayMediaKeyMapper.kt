package com.shilapi.xcertplay

import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.AirPlayHid

internal object CarPlayMediaKeyMapper {
    fun handles(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_MEDIA_REWIND,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_NEXT -> true
        else -> false
    }

    fun mediaIndex(keyCode: Int, action: Int, repeatCount: Int): Int? {
        if (action != KeyEvent.ACTION_DOWN || repeatCount != 0) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> AirPlayHid.MEDIA_PREVIOUS_TRACK_INDEX
            KeyEvent.KEYCODE_MEDIA_NEXT -> AirPlayHid.MEDIA_NEXT_TRACK_INDEX
            else -> null
        }
    }
}
