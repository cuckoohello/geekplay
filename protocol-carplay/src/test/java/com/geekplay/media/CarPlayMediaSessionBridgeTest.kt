package com.geekplay.media

import com.geekplay.iap2.message.Iap2MediaRemoteCommand
import com.geekplay.iap2.message.Iap2NowPlayingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class CarPlayMediaSessionBridgeTest {
    @Test
    fun displayOnlySessionPublishesMetadataButNeverOwnsMediaCommands() {
        val context = RuntimeEnvironment.getApplication()
        val owner = Any()
        var snapshot = CarPlayMediaSnapshot()
        val commands = mutableListOf<Iap2MediaRemoteCommand>()
        CarPlayMediaSessionBridge.observe { snapshot = it }
        try {
            CarPlayMediaSessionBridge.attach(context, owner, null)
            val metadata = Iap2NowPlayingState(title = "Podcast")
            CarPlayMediaSessionBridge.publish(owner, metadata)
            CarPlayMediaSessionBridge.setControlsAvailable(owner, true)
            assertEquals(metadata, snapshot.nowPlaying)
            assertFalse(snapshot.controlsAvailable)
            assertFalse(CarPlayMediaSessionBridge.send(Iap2MediaRemoteCommand.NEXT))

            CarPlayMediaSessionBridge.attach(context, owner) { commands += it; true }
            CarPlayMediaSessionBridge.setControlsAvailable(owner, true)
            assertTrue(snapshot.controlsAvailable)
            assertTrue(CarPlayMediaSessionBridge.send(Iap2MediaRemoteCommand.NEXT))
            assertEquals(listOf(Iap2MediaRemoteCommand.NEXT), commands)
            CarPlayMediaSessionBridge.detach(context, owner)
            assertFalse(snapshot.controlsAvailable)
            assertFalse(CarPlayMediaSessionBridge.send(Iap2MediaRemoteCommand.NEXT))
        } finally {
            CarPlayMediaSessionBridge.detach(context, owner)
            CarPlayMediaSessionBridge.observe(null)
        }
    }
}
