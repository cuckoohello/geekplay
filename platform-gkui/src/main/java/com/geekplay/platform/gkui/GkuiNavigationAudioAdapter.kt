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
            AUTO_MIXING -> NavigationAudioPolicy.HARDWARE
            else -> null
        }

    override fun prepareOutput(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        if (readPolicy() == expectedSystemPolicy(policy)) outputPlan(policy) else apply(policy)

    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan {
        val systemValue = when (policy) {
            NavigationAudioPolicy.MIX, NavigationAudioPolicy.SOFTWARE -> DIRECT_MIXING
            NavigationAudioPolicy.HARDWARE -> AUTO_MIXING
        }
        if (readPolicy() == expectedSystemPolicy(policy)) return outputPlan(policy)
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
        return outputPlan(policy)
    }

    private fun expectedSystemPolicy(policy: NavigationAudioPolicy): NavigationAudioPolicy =
        when (policy) {
            NavigationAudioPolicy.MIX, NavigationAudioPolicy.SOFTWARE -> NavigationAudioPolicy.MIX
            NavigationAudioPolicy.HARDWARE -> NavigationAudioPolicy.HARDWARE
        }

    private fun outputPlan(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = AudioManager.STREAM_MUSIC,
            focusGain = if (policy == NavigationAudioPolicy.SOFTWARE) {
                null
            } else {
                NavigationAudioFocusGain.MAY_DUCK
            },
            ducking = policy,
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
