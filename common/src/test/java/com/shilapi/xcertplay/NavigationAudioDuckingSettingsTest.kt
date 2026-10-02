package com.shilapi.xcertplay

import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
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
class NavigationAudioDuckingSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetSettings() {
        Settings.System.putString(
            context.contentResolver,
            NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            null,
        )
        AirPlayPersistence.saveNavigationAudioDuckingEnabled(context, false)
    }

    @Test
    fun missingGkuiSettingDefaultsToAutoMixing() {
        assertTrue(NavigationAudioDuckingSettings.load(context, isGkui = true))
    }

    @Test
    fun gkuiSettingRoundTripsThroughSystemSettings() {
        assertTrue(
            NavigationAudioDuckingSettings.save(
                context,
                isGkui = true,
                enabled = false,
            ),
        )
        assertEquals(
            NavigationAudioDuckingSettings.DIRECT_MIXING,
            Settings.System.getInt(
                context.contentResolver,
                NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            ),
        )
        assertFalse(NavigationAudioDuckingSettings.load(context, isGkui = true))

        assertTrue(
            NavigationAudioDuckingSettings.save(
                context,
                isGkui = true,
                enabled = true,
            ),
        )
        assertTrue(NavigationAudioDuckingSettings.load(context, isGkui = true))
    }

    @Test
    fun standardAndroidContinuesUsingAppPreferences() {
        Settings.System.putInt(
            context.contentResolver,
            NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            NavigationAudioDuckingSettings.DIRECT_MIXING,
        )

        assertTrue(
            NavigationAudioDuckingSettings.save(
                context,
                isGkui = false,
                enabled = true,
            ),
        )

        assertTrue(NavigationAudioDuckingSettings.load(context, isGkui = false))
        assertEquals(
            NavigationAudioDuckingSettings.DIRECT_MIXING,
            Settings.System.getInt(
                context.contentResolver,
                NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY,
            ),
        )
    }

    @Test
    fun systemWriterReceivesOnlyRawZeroOrOne() {
        val writes = mutableListOf<Pair<String, Int>>()

        assertEquals(
            Result.success(true),
            NavigationAudioDuckingSettings.writeGkui(enabled = false) { key, value ->
                writes += key to value
                true
            },
        )
        assertEquals(
            Result.success(true),
            NavigationAudioDuckingSettings.writeGkui(enabled = true) { key, value ->
                writes += key to value
                true
            },
        )
        assertEquals(
            listOf(
                NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY to
                    NavigationAudioDuckingSettings.DIRECT_MIXING,
                NavigationAudioDuckingSettings.GKUI_SYSTEM_KEY to
                    NavigationAudioDuckingSettings.AUTO_MIXING,
            ),
            writes,
        )
    }

    @Test
    fun failedOrThrowingSystemWriterIsReported() {
        assertEquals(
            Result.success(false),
            NavigationAudioDuckingSettings.writeGkui(enabled = true) { _, _ -> false },
        )
        assertTrue(
            NavigationAudioDuckingSettings.writeGkui(enabled = true) { _, _ ->
                throw SecurityException("denied")
            }.isFailure,
        )
    }
}
