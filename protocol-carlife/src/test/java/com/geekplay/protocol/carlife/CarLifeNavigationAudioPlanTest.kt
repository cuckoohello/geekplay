package com.geekplay.protocol.carlife

import android.media.AudioManager
import com.geekplay.platform.android.audio.NavigationAudioAdapter
import com.geekplay.platform.android.audio.NavigationAudioOutputPlan
import com.geekplay.vehicle.DisplaySize
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarLifeNavigationAudioPlanTest {
    @Test
    fun sharedNavigationPolicyIsAppliedWhenTheSessionIsCreated() {
        val applied = mutableListOf<NavigationAudioPolicy>()
        CarLifeSessionFactory.create(
            context = RuntimeEnvironment.getApplication(),
            request = CarLifeLaunchRequest(
                connectionMethod = CarLifeConnectionMethods.HOTSPOT,
                displaySize = DisplaySize(1_280, 720),
                navigationAudioPolicy = NavigationAudioPolicy.HARDWARE,
                wirelessEndpointProvider = object : CarLifeWirelessEndpointProvider {
                    override fun awaitPhoneAddress(
                        onStatus: (CarLifeStatus) -> Unit,
                    ): String = error("Session is not started by this test")

                    override fun close() = Unit
                },
            ),
            navigationAudioAdapter = NavigationAudioAdapter { policy ->
                applied += policy
                NavigationAudioOutputPlan(
                    streamType = AudioManager.STREAM_MUSIC,
                    focusGain = null,
                )
            },
        )

        assertEquals(listOf(NavigationAudioPolicy.HARDWARE), applied)
    }
}
