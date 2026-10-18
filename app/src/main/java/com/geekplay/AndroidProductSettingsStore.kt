package com.geekplay

import android.content.Context
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProductSettingsCodec
import com.geekplay.configuration.ProductSettingsDecodeResult

internal class AndroidProductSettingsStore(
    context: Context,
    private val defaults: ProductSettings,
    private val accepts: (ProductSettings) -> Boolean,
) : ProductSettingsPersistence {
    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun load(): ProductSettings {
        return when (val decoded = ProductSettingsCodec.decode(preferences.all, defaults)) {
            is ProductSettingsDecodeResult.Current ->
                decoded.settings.takeIf(accepts) ?: reset()
            is ProductSettingsDecodeResult.Reset -> {
                write(decoded.settings, commit = true)
                decoded.settings
            }
        }
    }

    @Synchronized
    override fun save(settings: ProductSettings) {
        require(accepts(settings)) {
            "Product settings contain identities not registered by this build"
        }
        write(settings, commit = false)
    }

    private fun reset(): ProductSettings =
        defaults.normalized().also { write(it, commit = true) }

    private fun write(settings: ProductSettings, commit: Boolean) {
        val editor = preferences.edit().clear()
        for ((key, value) in ProductSettingsCodec.encode(settings)) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is String -> editor.putString(key, value)
                else -> error("Unsupported Product Settings value for $key")
            }
        }
        if (commit) editor.commit() else editor.apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "geekplay_v1_product_settings"
    }
}
