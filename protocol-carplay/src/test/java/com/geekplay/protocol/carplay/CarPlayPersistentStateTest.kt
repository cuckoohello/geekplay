package com.geekplay.protocol.carplay

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarPlayPersistentStateTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        preferences().edit().clear().commit()
    }

    @Test
    fun wirelessOnboardingRequiresACompleteStoredControllerKey() {
        val state = CarPlayPersistentState(context)
        assertFalse(state.hasPairings())

        preferences().edit()
            .putStringSet("pairing_ids", setOf("phone"))
            .commit()
        assertFalse(state.hasPairings())

        preferences().edit()
            .putString("pairing.phone", "not-hex")
            .commit()
        assertFalse(state.hasPairings())

        preferences().edit()
            .putString("pairing.phone", "0102")
            .commit()
        assertTrue(state.hasPairings())
        assertTrue(CarPlaySessionFactory.hasKnownWirelessController(context))
    }

    private fun preferences() =
        context.getSharedPreferences("geekplay_v1_carplay_pairing", Context.MODE_PRIVATE)
}
