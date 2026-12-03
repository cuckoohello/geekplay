package com.geekplay.platform.gkui

import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GkuiNavigationAudioAdapterTest {
    private val route = e01Profile.audio.navigation
    @Test
    fun mixWritesDirectMixingButStillUsesTheOemNavigationFocusRoute() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest(
            writer = { key, value -> writes.add(key to value) },
            reader = { key -> writes.single { it.first == key }.second },
        ).apply(NavigationAudioPolicy.MIX).withRoute(route)

        assertEquals(
            listOf(
                GkuiNavigationAudioAdapter.SYSTEM_KEY to
                    GkuiNavigationAudioAdapter.DIRECT_MIXING,
            ),
            writes,
        )
        assertEquals(10, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun duckWritesAutoMixingAndUsesTheSameOemNavigationFocusRoute() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest(
            writer = { key, value -> writes.add(key to value) },
            reader = { key -> writes.single { it.first == key }.second },
        ).apply(NavigationAudioPolicy.DUCK).withRoute(route)

        assertEquals(
            listOf(
                GkuiNavigationAudioAdapter.SYSTEM_KEY to
                    GkuiNavigationAudioAdapter.AUTO_MIXING,
            ),
            writes,
        )
        assertEquals(10, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun initializesAndPreparesFromSystemWithoutWritingOverTheOemValue() {
        val adapter = GkuiNavigationAudioAdapter.forTest(
            writer = { _, _ -> error("Existing system policy must not be overwritten") },
            reader = { 1 },
        )
        assertEquals(NavigationAudioPolicy.DUCK, adapter.readPolicy())
        assertEquals(10, adapter.prepareOutput(NavigationAudioPolicy.MIX).withRoute(route).streamType)
        assertEquals(10, adapter.apply(NavigationAudioPolicy.DUCK).withRoute(route).streamType)
    }

    @Test
    fun adapterProvidesTheOemFocusHintForAnyConfiguredNavigationStream() {
        val adapter = GkuiNavigationAudioAdapter.forTest(
            writer = { _, _ -> error("Existing system value must not be overwritten") },
            reader = { 0 },
        )
        val plan = adapter.prepareOutput(NavigationAudioPolicy.DUCK).withRoute(com.geekplay.vehicle.audio.AudioOutputRoute(12, true))
        assertEquals(12, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun rejectedAndThrowingWritesSurfaceTypedFailures() {
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> false },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.DUCK).withRoute(route)
        }
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> throw SecurityException("denied") },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.DUCK).withRoute(route)
        }
    }

    @Test
    fun providerAcceptingTheWriteDoesNotProveThatDuckingTookEffect() {
        val error = assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> true },
                reader = { GkuiNavigationAudioAdapter.DIRECT_MIXING },
            ).apply(NavigationAudioPolicy.DUCK).withRoute(route)
        }

        assertEquals("GKUI NAVI_MIX_SWITCH read back 0; expected 1", error.message)
    }

    @Test
    fun unreadableSystemValueDoesNotConfirmThePolicy() {
        val error = assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> true },
                reader = { throw SecurityException("denied") },
            ).apply(NavigationAudioPolicy.MIX).withRoute(route)
        }

        assertEquals("Could not read back GKUI NAVI_MIX_SWITCH", error.message)
        assertEquals("denied", error.cause?.message)
    }
}
