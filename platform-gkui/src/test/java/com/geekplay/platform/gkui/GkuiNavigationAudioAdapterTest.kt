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
        ).apply(NavigationAudioPolicy.HARDWARE).withRoute(route)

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
    fun softwareWritesDirectMixingAndSkipsTheOemFocusHint() {
        val writes = mutableListOf<Pair<String, Int>>()
        val plan = GkuiNavigationAudioAdapter.forTest(
            writer = { key, value -> writes.add(key to value) },
            reader = { key -> writes.single { it.first == key }.second },
        ).apply(NavigationAudioPolicy.SOFTWARE).withRoute(route)

        assertEquals(
            listOf(
                GkuiNavigationAudioAdapter.SYSTEM_KEY to
                    GkuiNavigationAudioAdapter.DIRECT_MIXING,
            ),
            writes,
        )
        assertEquals(NavigationAudioPolicy.SOFTWARE, plan.ducking)
        assertEquals(null, plan.focusGain)
    }

    @Test
    fun prepareOutputKeepsAMatchingSystemValueWithoutWriting() {
        val adapter = GkuiNavigationAudioAdapter.forTest(
            writer = { _, _ -> error("A matching system value must not be overwritten") },
            reader = { GkuiNavigationAudioAdapter.AUTO_MIXING },
        )
        val plan = adapter.prepareOutput(NavigationAudioPolicy.HARDWARE).withRoute(route)
        assertEquals(NavigationAudioPolicy.HARDWARE, plan.ducking)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
    }

    @Test
    fun prepareOutputReappliesSoftwareDuckingWhenTheSystemStillDucksInHardware() {
        var value = GkuiNavigationAudioAdapter.AUTO_MIXING
        val writes = mutableListOf<Pair<String, Int>>()
        val adapter = GkuiNavigationAudioAdapter.forTest(
            writer = { key, next -> writes += key to next; value = next; true },
            reader = { value },
        )
        val plan = adapter.prepareOutput(NavigationAudioPolicy.SOFTWARE).withRoute(route)
        assertEquals(
            listOf(GkuiNavigationAudioAdapter.SYSTEM_KEY to GkuiNavigationAudioAdapter.DIRECT_MIXING),
            writes,
        )
        assertEquals(NavigationAudioPolicy.SOFTWARE, plan.ducking)
        assertEquals(null, plan.focusGain)
    }

    @Test
    fun adapterProvidesTheOemFocusHintForAnyConfiguredNavigationStream() {
        val adapter = GkuiNavigationAudioAdapter.forTest(
            writer = { _, _ -> error("Existing system value must not be overwritten") },
            reader = { GkuiNavigationAudioAdapter.DIRECT_MIXING },
        )
        val plan = adapter.prepareOutput(NavigationAudioPolicy.MIX)
            .withRoute(com.geekplay.vehicle.audio.AudioOutputRoute(12, true))
        assertEquals(12, plan.streamType)
        assertEquals(NavigationAudioFocusGain.MAY_DUCK, plan.focusGain)
        assertEquals(NavigationAudioPolicy.MIX, plan.ducking)
    }

    @Test
    fun rejectedAndThrowingWritesSurfaceTypedFailures() {
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> false },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.HARDWARE).withRoute(route)
        }
        assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> throw SecurityException("denied") },
                reader = { 0 },
            ).apply(NavigationAudioPolicy.HARDWARE).withRoute(route)
        }
    }

    @Test
    fun providerAcceptingTheWriteDoesNotProveThatDuckingTookEffect() {
        val error = assertThrows(NavigationAudioPolicyException::class.java) {
            GkuiNavigationAudioAdapter.forTest(
                    writer = { _, _ -> true },
                reader = { GkuiNavigationAudioAdapter.DIRECT_MIXING },
            ).apply(NavigationAudioPolicy.HARDWARE).withRoute(route)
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
