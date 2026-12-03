package com.geekplay.platform.gkui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.audio.NavigationAudioPolicy

class GkuiNavigationAudioAdapter private constructor(
    private val writeSystemSetting: (String, Int) -> Boolean,
    private val readSystemSetting: (String) -> Int,
) : NavigationAudioAdapter {
    override val supportsPolicyReadback: Boolean get() = true

    constructor(context: Context) : this(
        writeSystemSetting = { key, value ->
            Settings.System.putInt(context.applicationContext.contentResolver, key, value)
        },
        readSystemSetting = { key ->
            Settings.System.getInt(context.applicationContext.contentResolver, key)
        },
    )

    override fun readPolicy(): NavigationAudioPolicy? =
        when (try { readSystemSetting(SYSTEM_KEY) } catch (_: Exception) { null }) {
            DIRECT_MIXING -> NavigationAudioPolicy.MIX
            AUTO_MIXING -> NavigationAudioPolicy.DUCK
            else -> null
        }

    override fun prepareOutput(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        if (readPolicy() != null) outputPlan() else apply(policy)

    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan {
        val systemValue = when (policy) {
            NavigationAudioPolicy.MIX -> DIRECT_MIXING
            NavigationAudioPolicy.DUCK -> AUTO_MIXING
        }
        if (readPolicy() == policy) return outputPlan()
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
        val actualValue = try {
            readSystemSetting(SYSTEM_KEY)
        } catch (error: Exception) {
            throw NavigationAudioPolicyException("Could not read back GKUI $SYSTEM_KEY", error)
        }
        if (actualValue != systemValue) {
            throw NavigationAudioPolicyException("GKUI $SYSTEM_KEY read back $actualValue; expected $systemValue")
        }
        return outputPlan()
    }

    private fun outputPlan(): NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = NavigationAudioFocusGain.MAY_DUCK,
        )

    internal companion object {
        const val SYSTEM_KEY = "NAVI_MIX_SWITCH"
        const val DIRECT_MIXING = 0
        const val AUTO_MIXING = 1

        fun forTest(
            writer: (String, Int) -> Boolean,
            reader: (String) -> Int,
        ): GkuiNavigationAudioAdapter = GkuiNavigationAudioAdapter(writer, reader)
    }
}
