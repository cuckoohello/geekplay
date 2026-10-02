package com.shilapi.xcertplay

import android.media.AudioManager

internal enum class NavigationAudioFocusResult {
    GRANTED,
    REJECTED,
}

internal enum class NavigationAudioFocusGain(val platformValue: Int) {
    MAY_DUCK(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
}

internal enum class NavigationMixingStyle(
    val originalMode: Int,
    val focusGain: NavigationAudioFocusGain?,
) {
    DIRECT(
        originalMode = 1,
        focusGain = null,
    ),
    DUCK(
        originalMode = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
        focusGain = NavigationAudioFocusGain.MAY_DUCK,
    ),
}

internal fun navigationMixingStyle(
    isGkui: Boolean,
    duckingEnabled: Boolean,
): NavigationMixingStyle =
    if (isGkui || duckingEnabled) NavigationMixingStyle.DUCK else NavigationMixingStyle.DIRECT

internal class NavigationAudioFocusController(
    private val requestFocus: (Int, NavigationAudioFocusGain) -> Boolean,
    private val abandonFocus: () -> Unit,
) {
    private var activeRequest: FocusRequest? = null

    fun update(
        streamType: Int,
        focusGain: NavigationAudioFocusGain,
    ): NavigationAudioFocusResult {
        val request = FocusRequest(streamType, focusGain)
        if (activeRequest == request) return NavigationAudioFocusResult.GRANTED
        deactivate()
        return if (requestFocus(streamType, focusGain)) {
            activeRequest = request
            NavigationAudioFocusResult.GRANTED
        } else {
            NavigationAudioFocusResult.REJECTED
        }
    }

    fun deactivate() {
        if (activeRequest == null) return
        activeRequest = null
        abandonFocus()
    }

    private data class FocusRequest(
        val streamType: Int,
        val focusGain: NavigationAudioFocusGain,
    )
}
