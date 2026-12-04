package com.geekplay.platform.android.audio

import android.media.AudioManager
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.audio.AudioOutputRoute

enum class NavigationAudioFocusGain(
    val platformValue: Int,
) {
    MAY_DUCK(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
}

data class NavigationAudioOutputPlan(
    val streamType: Int,
    val focusGain: NavigationAudioFocusGain?,
    val useLegacyStream: Boolean = false,
    /** How this platform lowers media under navigation guidance. */
    val ducking: NavigationAudioPolicy = NavigationAudioPolicy.MIX,
) {
    fun withRoute(route: AudioOutputRoute): NavigationAudioOutputPlan = copy(
        streamType = route.channel ?: AudioManager.STREAM_MUSIC,
        useLegacyStream = route.channel != null,
        focusGain = focusGain.takeIf { route.requestFocus },
    )
}

class NavigationAudioPolicyException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Applies one user policy to the current head unit and returns its Android audio route.
 *
 * [readPolicy] reports the platform's hardware mixing state only: [NavigationAudioPolicy.MIX] or
 * [NavigationAudioPolicy.HARDWARE]. [NavigationAudioPolicy.SOFTWARE] is GeekPlay-side and never
 * comes from the system readback.
 */
fun interface NavigationAudioAdapter {
    val supportsPolicyReadback: Boolean get() = false

    fun readPolicy(): NavigationAudioPolicy? = null

    fun prepareOutput(policy: NavigationAudioPolicy): NavigationAudioOutputPlan = apply(policy)

    @Throws(NavigationAudioPolicyException::class)
    fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan
}

object StandardAndroidNavigationAudioAdapter : NavigationAudioAdapter {
    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = null,
            ducking = when (policy) {
                NavigationAudioPolicy.MIX -> NavigationAudioPolicy.MIX
                NavigationAudioPolicy.SOFTWARE -> NavigationAudioPolicy.SOFTWARE
                // Hardware ducking needs an OEM mixer; the standard path lowers media in GeekPlay.
                NavigationAudioPolicy.HARDWARE -> NavigationAudioPolicy.SOFTWARE
            },
        )
}
