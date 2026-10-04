package com.shilapi.xcertplay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayThemeModePersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("xcertplay_airplay", 0)

    @Before
    @After
    fun resetThemeMode() {
        preferences.edit().remove("carplay_theme_mode").commit()
    }

    @Test
    fun defaultsToAutomaticAndRoundTripsEveryMode() {
        assertEquals(CarPlayThemeMode.AUTO, AirPlayPersistence.loadCarPlayThemeMode(context))

        CarPlayThemeMode.entries.forEach { mode ->
            AirPlayPersistence.saveCarPlayThemeMode(context, mode)
            assertEquals(mode, AirPlayPersistence.loadCarPlayThemeMode(context))
            assertEquals(mode.name, preferences.getString("carplay_theme_mode", null))
        }
    }

    @Test
    fun invalidStoredValueFallsBackToAutomatic() {
        preferences.edit().putString("carplay_theme_mode", "INVALID").commit()

        assertEquals(CarPlayThemeMode.AUTO, AirPlayPersistence.loadCarPlayThemeMode(context))
    }

    @Test
    fun observerReportsSavedThemeWithoutReconnectionState() {
        val observed = mutableListOf<CarPlayThemeMode>()
        val listener = AirPlayPersistence.observeCarPlayThemeMode(context, observed::add)
        try {
            AirPlayPersistence.saveCarPlayThemeMode(context, CarPlayThemeMode.DARK)
            assertEquals(listOf(CarPlayThemeMode.DARK), observed)
        } finally {
            AirPlayPersistence.stopObservingCarPlayThemeMode(context, listener)
        }
    }
}
