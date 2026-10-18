package com.geekplay.platform.gkui

import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GkuiNavigationAudioAdapterTest {
    @Test
    fun mixWritesDirectMixingButStillUsesTheOemNavigationFocusRoute() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest { key, value ->
            writes += key to value
            true
        }.apply(NavigationAudioPolicy.MIX)

        assertEquals(
            listOf(
                GkuiNavigationAudioAdapter.SYSTEM_KEY to
                    GkuiNavigationAudioAdapter.DIRECT_MIXING,
            ),
            writes,
        )
        assertEquals(GkuiNavigationAudioAdapter.NAVIGATION_STREAM_TYPE, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun duckWritesAutoMixingAndUsesTheSameOemNavigationFocusRoute() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest { key, value ->
            writes += key to value
            true
        }.apply(NavigationAudioPolicy.DUCK)

        assertEquals(
            listOf(
                GkuiNavigationAudioAdapter.SYSTEM_KEY to
                    GkuiNavigationAudioAdapter.AUTO_MIXING,
            ),
            writes,
        )
        assertEquals(GkuiNavigationAudioAdapter.NAVIGATION_STREAM_TYPE, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun rejectedAndThrowingWritesSurfaceTypedFailures() {
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest { _, _ -> false }
                .apply(NavigationAudioPolicy.DUCK)
        }
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest { _, _ ->
                throw SecurityException("denied")
            }.apply(NavigationAudioPolicy.DUCK)
        }
    }
}
