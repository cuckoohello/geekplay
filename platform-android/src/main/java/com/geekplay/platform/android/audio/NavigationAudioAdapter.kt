package com.geekplay.platform.android.audio

import android.media.AudioManager
import com.geekplay.vehicle.audio.NavigationAudioPolicy

enum class NavigationAudioFocusGain(
    val platformValue: Int,
) {
    MAY_DUCK(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
}

data class NavigationAudioOutputPlan(
    val streamType: Int,
    val focusGain: NavigationAudioFocusGain?,
)

class NavigationAudioPolicyException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Applies one user policy to the current head unit and returns its Android audio route.
 */
fun interface NavigationAudioAdapter {
    @Throws(NavigationAudioPolicyException::class)
    fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan
}

object StandardAndroidNavigationAudioAdapter : NavigationAudioAdapter {
    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = when (policy) {
                NavigationAudioPolicy.MIX -> null
                NavigationAudioPolicy.DUCK -> NavigationAudioFocusGain.MAY_DUCK
            },
        )
}
