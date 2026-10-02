package com.shilapi.xcertplay

import android.content.Context
import android.provider.Settings
import android.util.Log

internal object NavigationAudioDuckingSettings {
    private const val TAG = "NavigationMixSetting"
    internal const val GKUI_SYSTEM_KEY = "NAVI_MIX_SWITCH"
    internal const val DIRECT_MIXING = 0
    internal const val AUTO_MIXING = 1

    fun load(context: Context, isGkui: Boolean): Boolean {
        if (!isGkui) {
            return AirPlayPersistence.loadNavigationAudioDuckingEnabled(context)
        }
        return readGkui { key, defaultValue ->
            Settings.System.getInt(context.contentResolver, key, defaultValue)
        }.getOrElse { error ->
            Log.w(TAG, "Unable to read $GKUI_SYSTEM_KEY; using auto mixing", error)
            true
        }
    }

    fun save(context: Context, isGkui: Boolean, enabled: Boolean): Boolean {
        if (!isGkui) {
            AirPlayPersistence.saveNavigationAudioDuckingEnabled(context, enabled)
            return true
        }
        val saved = writeGkui(enabled) { key, value ->
            Settings.System.putInt(
                context.contentResolver,
                key,
                value,
            )
        }.getOrElse { error ->
            Log.w(TAG, "Unable to write $GKUI_SYSTEM_KEY", error)
            false
        }
        if (!saved) {
            Log.w(TAG, "System provider rejected $GKUI_SYSTEM_KEY")
        }
        return saved
    }

    internal fun readGkui(reader: (String, Int) -> Int): Result<Boolean> =
        runCatching { enabledFromSystemValue(reader(GKUI_SYSTEM_KEY, AUTO_MIXING)) }

    internal fun writeGkui(
        enabled: Boolean,
        writer: (String, Int) -> Boolean,
    ): Result<Boolean> = runCatching { writer(GKUI_SYSTEM_KEY, systemValue(enabled)) }

    internal fun enabledFromSystemValue(value: Int): Boolean = value == AUTO_MIXING

    internal fun systemValue(enabled: Boolean): Int =
        if (enabled) AUTO_MIXING else DIRECT_MIXING
}
