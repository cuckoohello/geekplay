package com.geekplay.platform.android.audio

import android.media.AudioManager
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationAudioAdapterTest {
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
}
