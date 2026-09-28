package com.shilapi.xcertplay

import com.shilapi.xcertplay.media.NavigationAudioRoute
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
class NavigationAudioPersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetPreference() {
        AirPlayPersistence.saveNavigationAudioStreamType(
            context,
            NavigationAudioRoute.DEFAULT_STREAM_TYPE,
        )
        AirPlayPersistence.saveNavigationAudioDuckingEnabled(context, false)
    }

    @Test
    fun selectableStreamsRoundTripThroughPreferences() {
        NavigationAudioRoute.selectableStreamTypes.forEach { streamType ->
            AirPlayPersistence.saveNavigationAudioStreamType(context, streamType)
            assertEquals(streamType, AirPlayPersistence.loadNavigationAudioStreamType(context))
        }
    }

    @Test
    fun unsupportedStreamIsSanitizedBeforePersistence() {
        AirPlayPersistence.saveNavigationAudioStreamType(context, 99)

        assertEquals(
            NavigationAudioRoute.DEFAULT_STREAM_TYPE,
            AirPlayPersistence.loadNavigationAudioStreamType(context),
        )
    }

    @Test
    fun musicDuckingDefaultsToDisabled() {
        context.getSharedPreferences("xcertplay_airplay", 0).edit()
            .remove("navigation_audio_ducking_enabled")
            .commit()

        assertFalse(AirPlayPersistence.loadNavigationAudioDuckingEnabled(context))
    }

    @Test
    fun musicDuckingRoundTripsThroughPreferences() {
        AirPlayPersistence.saveNavigationAudioDuckingEnabled(context, true)
        assertTrue(AirPlayPersistence.loadNavigationAudioDuckingEnabled(context))

        AirPlayPersistence.saveNavigationAudioDuckingEnabled(context, false)
        assertFalse(AirPlayPersistence.loadNavigationAudioDuckingEnabled(context))
    }
}
