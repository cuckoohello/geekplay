package com.shilapi.xcertplay

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkModeTest {
    @Test
    fun darkModeIsDetectedWithUnrelatedConfigurationBits() {
        assertTrue(isDarkMode(Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_CAR))
    }

    @Test
    fun lightAndUndefinedModesAreNotDark() {
        assertFalse(isDarkMode(Configuration.UI_MODE_NIGHT_NO))
        assertFalse(isDarkMode(Configuration.UI_MODE_NIGHT_UNDEFINED))
    }

    @Test
    fun automaticThemeFollowsSystemNightMask() {
        assertTrue(
            resolveCarPlayDarkMode(
                CarPlayThemeMode.AUTO,
                Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_CAR,
            ),
        )
        assertFalse(
            resolveCarPlayDarkMode(
                CarPlayThemeMode.AUTO,
                Configuration.UI_MODE_NIGHT_NO or Configuration.UI_MODE_TYPE_CAR,
            ),
        )
    }

    @Test
    fun forcedThemesIgnoreSystemNightMask() {
        assertFalse(
            resolveCarPlayDarkMode(CarPlayThemeMode.LIGHT, Configuration.UI_MODE_NIGHT_YES),
        )
        assertTrue(
            resolveCarPlayDarkMode(CarPlayThemeMode.DARK, Configuration.UI_MODE_NIGHT_NO),
        )
    }

    @Test
    fun missingAndUnknownPersistedValuesFallBackToAutomatic() {
        assertEquals(CarPlayThemeMode.AUTO, CarPlayThemeMode.fromPersistedValue(null))
        assertEquals(CarPlayThemeMode.AUTO, CarPlayThemeMode.fromPersistedValue("UNKNOWN"))
        CarPlayThemeMode.entries.forEach { mode ->
            assertEquals(mode, CarPlayThemeMode.fromPersistedValue(mode.name))
        }
    }
}
