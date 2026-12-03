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
        var snapshot = ProjectionMediaSnapshot()
        val commands = mutableListOf<Iap2MediaRemoteCommand>()
        ProjectionMediaSessionBridge.observe { snapshot = it }
        try {
            CarPlayMediaSessionBridge.attach(context, owner, null)
            val metadata = Iap2NowPlayingState(title = "Podcast")
            CarPlayMediaSessionBridge.publish(owner, metadata)
            CarPlayMediaSessionBridge.setControlsAvailable(owner, true)
            assertEquals("Podcast", snapshot.nowPlaying?.title)
            assertFalse(snapshot.controlsAvailable)
            assertFalse(ProjectionMediaSessionBridge.send(ProjectionMediaCommand.NEXT))

            CarPlayMediaSessionBridge.attach(context, owner) { commands += it; true }
            CarPlayMediaSessionBridge.setControlsAvailable(owner, true)
            assertTrue(snapshot.controlsAvailable)
            assertTrue(ProjectionMediaSessionBridge.send(ProjectionMediaCommand.NEXT))
            assertEquals(listOf(Iap2MediaRemoteCommand.NEXT), commands)
            CarPlayMediaSessionBridge.detach(context, owner)
            assertFalse(snapshot.controlsAvailable)
            assertFalse(ProjectionMediaSessionBridge.send(ProjectionMediaCommand.NEXT))
        } finally {
            CarPlayMediaSessionBridge.detach(context, owner)
            ProjectionMediaSessionBridge.observe(null)
        }
    }
}
