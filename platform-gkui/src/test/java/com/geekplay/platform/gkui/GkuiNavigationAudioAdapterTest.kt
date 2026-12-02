package com.geekplay.platform.gkui

import com.geekplay.platform.android.audio.NavigationAudioFocusGain
import com.geekplay.platform.android.audio.NavigationAudioPolicyException
import com.geekplay.vehicle.HeadUnitNavigationAudioProfile
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GkuiNavigationAudioAdapterTest {
    private val route = requireNotNull(e01Profile.audio.navigation)
    @Test
    fun mixWritesDirectMixingButStillUsesTheOemNavigationFocusRoute() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest(
            route = route,
            writer = { key, value -> writes.add(key to value) },
            reader = { key -> writes.single { it.first == key }.second },
        ).apply(NavigationAudioPolicy.MIX)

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
            route = route,
            writer = { key, value -> writes.add(key to value) },
            reader = { key -> writes.single { it.first == key }.second },
        ).apply(NavigationAudioPolicy.DUCK)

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
            route = route,
            writer = { _, _ -> error("Existing system policy must not be overwritten") },
            reader = { 1 },
        )
        assertEquals(NavigationAudioPolicy.DUCK, adapter.readPolicy())
        assertEquals(10, adapter.prepareOutput(NavigationAudioPolicy.MIX).streamType)
        assertEquals(10, adapter.apply(NavigationAudioPolicy.DUCK).streamType)
    }

    @Test
    fun differentProfileCanMixWithoutFocusAndUsesItsOwnNavigationStream() {
        val adapter = GkuiNavigationAudioAdapter.forTest(
            route = HeadUnitNavigationAudioProfile(12, false),
            writer = { _, _ -> error("Existing system value must not be overwritten") },
            reader = { 0 },
        )
        val plan = adapter.prepareOutput(NavigationAudioPolicy.DUCK)
        assertEquals(12, plan.streamType)
        assertEquals(null, plan.focusGain)
    }

    @Test
    fun rejectedAndThrowingWritesSurfaceTypedFailures() {
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                route = route,
                writer = { _, _ -> false },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.DUCK)
        }
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                route = route,
                writer = { _, _ -> throw SecurityException("denied") },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.DUCK)
        }
    }

    @Test
    fun providerAcceptingTheWriteDoesNotProveThatDuckingTookEffect() {
        val error = assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                route = route,
                writer = { _, _ -> true },
                reader = { GkuiNavigationAudioAdapter.DIRECT_MIXING },
            ).apply(NavigationAudioPolicy.DUCK)
        }

        assertEquals("GKUI NAVI_MIX_SWITCH read back 0; expected 1", error.message)
    }

    @Test
    fun unreadableSystemValueDoesNotConfirmThePolicy() {
        val error = assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                route = route,
                writer = { _, _ -> true },
                reader = { throw SecurityException("denied") },
            ).apply(NavigationAudioPolicy.MIX)
        }

        assertEquals("Could not read back GKUI NAVI_MIX_SWITCH", error.message)
        assertEquals("denied", error.cause?.message)
    }
}
