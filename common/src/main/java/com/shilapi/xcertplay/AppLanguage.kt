package com.shilapi.xcertplay

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

enum class AppLanguage(
    val preferenceValue: String,
    val locale: Locale,
) {
    SIMPLIFIED_CHINESE("zh-CN", Locale.forLanguageTag("zh-CN")),
    ENGLISH("en", Locale.ENGLISH),
    ;

    fun wrap(context: Context): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }

    fun matches(configuration: Configuration): Boolean {
        val activeLocale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            configuration.locale
        }
        return activeLocale.language == locale.language &&
            (locale.country.isEmpty() || activeLocale.country == locale.country)
    }

    companion object {
        val DEFAULT = SIMPLIFIED_CHINESE

        fun fromPreference(value: String?): AppLanguage =
            entries.firstOrNull { it.preferenceValue == value } ?: DEFAULT
    }
}
