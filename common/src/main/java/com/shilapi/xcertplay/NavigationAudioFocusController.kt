package com.shilapi.xcertplay

import android.media.AudioManager

internal enum class NavigationAudioFocusResult {
    GRANTED,
    REJECTED,
}

internal enum class NavigationAudioFocusGain(val platformValue: Int) {
    TRANSIENT(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT),
    MAY_DUCK(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
}

internal fun navigationAudioFocusGain(
    duckingEnabled: Boolean,
    allowRoutingFocusWithoutDucking: Boolean = false,
): NavigationAudioFocusGain? = when {
    duckingEnabled -> NavigationAudioFocusGain.TRANSIENT
    allowRoutingFocusWithoutDucking -> NavigationAudioFocusGain.MAY_DUCK
    else -> null
}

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
