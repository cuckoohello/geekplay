package com.geekplay.platform.gkui

import android.content.Context
import android.provider.Settings
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.HeadUnitNavigationAudioProfile
import com.geekplay.vehicle.audio.NavigationAudioPolicy

class GkuiNavigationAudioAdapter private constructor(
    private val route: HeadUnitNavigationAudioProfile,
    private val writeSystemSetting: (String, Int) -> Boolean,
    private val readSystemSetting: (String) -> Int,
) : NavigationAudioAdapter {
    override val supportsPolicyReadback: Boolean get() = true

    constructor(context: Context, route: HeadUnitNavigationAudioProfile) : this(
        route = route,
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
        readPolicy()?.let(::outputPlan) ?: apply(policy)

    override fun apply(policy: NavigationAudioPolicy): NavigationAudioOutputPlan {
        val systemValue = when (policy) {
            NavigationAudioPolicy.MIX -> DIRECT_MIXING
            NavigationAudioPolicy.DUCK -> AUTO_MIXING
        }
        if (readPolicy() == policy) return outputPlan(policy)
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

    private fun outputPlan(policy: NavigationAudioPolicy): NavigationAudioOutputPlan =
        NavigationAudioOutputPlan(
            streamType = route.streamType,
            focusGain = NavigationAudioFocusGain.MAY_DUCK.takeIf {
                route.focusRequiredForMix || policy == NavigationAudioPolicy.DUCK
            },
            useLegacyStream = true,
        )

    internal companion object {
        const val SYSTEM_KEY = "NAVI_MIX_SWITCH"
        const val DIRECT_MIXING = 0
        const val AUTO_MIXING = 1

        fun forTest(
            route: HeadUnitNavigationAudioProfile,
            writer: (String, Int) -> Boolean,
            reader: (String) -> Int,
        ): GkuiNavigationAudioAdapter = GkuiNavigationAudioAdapter(route, writer, reader)
    }
}
