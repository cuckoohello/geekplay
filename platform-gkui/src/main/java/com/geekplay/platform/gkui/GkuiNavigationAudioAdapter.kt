package com.geekplay.platform.gkui

import android.content.Context
import android.provider.Settings
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.audio.NavigationAudioPolicy

class GkuiNavigationAudioAdapter private constructor(
    private val writeSystemSetting: (String, Int) -> Boolean,
) : NavigationAudioAdapter {
    constructor(context: Context) : this(
        writeSystemSetting = { key, value ->
            Settings.System.putInt(context.applicationContext.contentResolver, key, value)
        },
    )

    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan {
        val systemValue = when (policy) {
            NavigationAudioPolicy.MIX -> DIRECT_MIXING
            NavigationAudioPolicy.DUCK -> AUTO_MIXING
        }
        val saved = try {
            writeSystemSetting(SYSTEM_KEY, systemValue)
        } catch (error: Throwable) {
            if (error is Error) throw error
            throw NavigationAudioPolicyException(
                "GKUI rejected $SYSTEM_KEY=$systemValue",
                error,
            )
        }
        if (!saved) {
            throw NavigationAudioPolicyException(
                "GKUI system provider rejected $SYSTEM_KEY=$systemValue",
            )
        }
        return NavigationAudioOutputPlan(
            streamType = NAVIGATION_STREAM_TYPE,
            // GKUI classifies stream 10 through audio focus; its system key decides MIX vs DUCK.
            focusGain = NavigationAudioFocusGain.MAY_DUCK,
        )
    }

    internal companion object {
        const val SYSTEM_KEY = "NAVI_MIX_SWITCH"
        const val DIRECT_MIXING = 0
        const val AUTO_MIXING = 1
        const val NAVIGATION_STREAM_TYPE = 10

        fun forTest(
            writer: (String, Int) -> Boolean,
        ): GkuiNavigationAudioAdapter = GkuiNavigationAudioAdapter(writer)
    }
}
