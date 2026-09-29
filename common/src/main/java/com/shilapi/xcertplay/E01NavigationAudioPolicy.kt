package com.shilapi.xcertplay

import android.content.Context
import android.provider.Settings

private fun alfusAvailability(context: Context): () -> Boolean = {
    runCatching {
        Class.forName(
            E01NavigationAudioPolicy.ALFUS_AUDIO_MANAGER_CLASS,
            false,
            context.classLoader,
        )
    }.isSuccess
}

private fun navigationMixSettingReader(context: Context): () -> Int = {
    Settings.System.getInt(
        context.contentResolver,
        E01NavigationAudioPolicy.MIX_SETTING,
        E01NavigationAudioPolicy.MIX_UNKNOWN,
    )
}

private fun navigationMixSettingWriter(context: Context): (Int) -> Boolean = { value ->
    Settings.System.putInt(
        context.contentResolver,
        E01NavigationAudioPolicy.MIX_SETTING,
        value,
    )
}

internal enum class E01NavigationMixStatus {
    APPLIED,
    UNSUPPORTED,
    FAILED,
}

internal data class E01NavigationMixResult(
    val status: E01NavigationMixStatus,
    val requestedValue: Int?,
    val actualValue: Int?,
) {
    val suppressesDucking: Boolean
        get() = status == E01NavigationMixStatus.APPLIED &&
            actualValue == E01NavigationAudioPolicy.MIX_DISABLED
}

internal class E01NavigationAudioPolicy(
    private val isAlfusAvailable: () -> Boolean,
    private val readMixSetting: () -> Int,
    private val writeMixSetting: (Int) -> Boolean,
) {
    constructor(context: Context) : this(
        isAlfusAvailable = alfusAvailability(context),
        readMixSetting = navigationMixSettingReader(context),
        writeMixSetting = navigationMixSettingWriter(context),
    )

    fun apply(duckingEnabled: Boolean): E01NavigationMixResult {
        if (!isAlfusAvailable()) {
            return E01NavigationMixResult(
                status = E01NavigationMixStatus.UNSUPPORTED,
                requestedValue = null,
                actualValue = null,
            )
        }
        val requestedValue = if (duckingEnabled) MIX_ENABLED else MIX_DISABLED
        return runCatching {
            val previousValue = readMixSetting()
            if (previousValue != requestedValue) {
                writeMixSetting(requestedValue)
            }
            val actualValue = readMixSetting()
            E01NavigationMixResult(
                status = if (actualValue == requestedValue) {
                    E01NavigationMixStatus.APPLIED
                } else {
                    E01NavigationMixStatus.FAILED
                },
                requestedValue = requestedValue,
                actualValue = actualValue,
            )
        }.getOrElse {
            E01NavigationMixResult(
                status = E01NavigationMixStatus.FAILED,
                requestedValue = requestedValue,
                actualValue = null,
            )
        }
    }

    companion object {
        const val MIX_SETTING = "NAVI_MIX_SWITCH"
        const val MIX_DISABLED = 0
        const val MIX_ENABLED = 1
        const val MIX_UNKNOWN = -1
        internal const val ALFUS_AUDIO_MANAGER_CLASS = "com.neusoft.aam.AlfusAudioManager"
    }
}
