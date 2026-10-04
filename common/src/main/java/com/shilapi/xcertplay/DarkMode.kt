package com.shilapi.xcertplay

import android.content.res.Configuration

enum class CarPlayThemeMode {
    AUTO,
    LIGHT,
    DARK,
    ;

    companion object {
        fun fromPersistedValue(value: String?): CarPlayThemeMode =
            entries.firstOrNull { it.name == value } ?: AUTO
    }
}

internal fun isDarkMode(uiMode: Int): Boolean =
    uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

internal fun resolveCarPlayDarkMode(
    themeMode: CarPlayThemeMode,
    systemUiMode: Int,
): Boolean = when (themeMode) {
    CarPlayThemeMode.AUTO -> isDarkMode(systemUiMode)
    CarPlayThemeMode.LIGHT -> false
    CarPlayThemeMode.DARK -> true
}
