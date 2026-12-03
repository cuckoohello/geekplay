package com.geekplay.platform.android.audio

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class NavigationAudioAdapterTest {
    @Test
    fun publicFocusSwitchAllowsStrategyFocusButDoesNotCreateFocusForMixing() {
        val enabled = com.geekplay.vehicle.audio.AudioOutputRoute(0, true)
        val disabled = enabled.copy(requestFocus = false)
        val mix = StandardAndroidNavigationAudioAdapter.apply(NavigationAudioPolicy.MIX)
        val duck = StandardAndroidNavigationAudioAdapter.apply(NavigationAudioPolicy.DUCK)
        assertNull(mix.withRoute(enabled).focusGain)
        assertNull(duck.withRoute(disabled).focusGain)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, duck.withRoute(enabled).focusGain)
        assertEquals(0, duck.withRoute(enabled).streamType)
        assertTrue(duck.withRoute(enabled).useLegacyStream)
        assertEquals(AudioManager.STREAM_MUSIC, duck.withRoute(enabled.copy(channel = null)).streamType)
        val oemPlan = NavigationAudioOutputPlan(10, NavigationAudioFocusGain.MAY_DUCK, true)
        val system = oemPlan.withRoute(enabled.copy(channel = null))
        assertEquals(AudioManager.STREAM_MUSIC, system.streamType)
        assertFalse(system.useLegacyStream)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, system.focusGain)
    }
    private lateinit var context: Context
    private lateinit var manager: AudioManager
    private lateinit var shadow: ShadowAudioManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadow = shadowOf(manager)
        shadow.setStreamVolume(5)
        shadow.setIsStreamMute(AudioManager.STREAM_MUSIC, false)
    }

    @Test
    fun mixUsesThePublicMusicStreamWithoutAudioFocus() {
        val plan = StandardAndroidNavigationAudioAdapter.apply(NavigationAudioPolicy.MIX)

        assertEquals(AudioManager.STREAM_MUSIC, plan.streamType)
        assertNull(plan.focusGain)
    }

    @Test
    fun duckUsesThePublicMusicStreamWithMayDuckFocus() {
        val plan = StandardAndroidNavigationAudioAdapter.apply(NavigationAudioPolicy.DUCK)

        assertEquals(AudioManager.STREAM_MUSIC, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun mediaMuteStateReadsMusicStreamWithoutChangingIt() {
        shadow.setIsStreamMute(AudioManager.STREAM_MUSIC, true)
        assertTrue(AndroidMediaMuteState(context).isMuted())
        assertTrue(manager.isStreamMute(AudioManager.STREAM_MUSIC))

        shadow.setIsStreamMute(AudioManager.STREAM_MUSIC, false)
        assertFalse(AndroidMediaMuteState(context).isMuted())
        assertFalse(manager.isStreamMute(AudioManager.STREAM_MUSIC))

        shadow.setStreamVolume(0)
        assertTrue(AndroidMediaMuteState(context).isMuted())
        assertEquals(0, manager.getStreamVolume(AudioManager.STREAM_MUSIC))
    }

    @Test
    fun mediaMuteObserverPublishesOnlyStateChangesAndStopsCleanly() {
        val state = AndroidMediaMuteState(context)
        var changes = 0
        state.observe { changes++ }

        context.contentResolver.notifyChange(Settings.System.CONTENT_URI, null)
        ShadowLooper.shadowMainLooper().idle()
        assertEquals(0, changes)

        shadow.setIsStreamMute(AudioManager.STREAM_MUSIC, true)
        context.contentResolver.notifyChange(Settings.System.CONTENT_URI, null)
        ShadowLooper.shadowMainLooper().idle()
        assertEquals(1, changes)

        state.stopObserving()
        shadow.setIsStreamMute(AudioManager.STREAM_MUSIC, false)
        context.contentResolver.notifyChange(Settings.System.CONTENT_URI, null)
        ShadowLooper.shadowMainLooper().idle()
        assertEquals(1, changes)
    }
}
