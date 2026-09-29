package com.shilapi.xcertplay

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayFeaturePersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("xcertplay_airplay", 0)

    @Before
    @After
    fun resetPreferences() {
        preferences.edit()
            .remove("wired_enabled")
            .remove("wireless_enabled")
            .remove("hud_enabled")
            .remove("steering_wheel_siri_enabled")
            .commit()
    }

    @Test
    fun defaultsPreserveExistingWiredHudAndSiriBehavior() {
        assertTrue(AirPlayPersistence.loadWiredEnabled(context))
        assertFalse(AirPlayPersistence.loadWirelessEnabled(context))
        assertTrue(AirPlayPersistence.loadHudEnabled(context))
        assertTrue(AirPlayPersistence.loadSteeringWheelSiriEnabled(context))
    }

    @Test
    fun featureSwitchesRoundTripIndependently() {
        AirPlayPersistence.saveWiredEnabled(context, false)
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveHudEnabled(context, false)
        AirPlayPersistence.saveSteeringWheelSiriEnabled(context, false)

        assertFalse(AirPlayPersistence.loadWiredEnabled(context))
        assertTrue(AirPlayPersistence.loadWirelessEnabled(context))
        assertFalse(AirPlayPersistence.loadHudEnabled(context))
        assertFalse(AirPlayPersistence.loadSteeringWheelSiriEnabled(context))
    }
}
