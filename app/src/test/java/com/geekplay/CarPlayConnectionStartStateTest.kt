package com.geekplay

import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayConnectionStartStateTest {
    @Test
    fun homeSelectionClearsAUsbOverrideWithoutRequestingAnotherConnection() {
        val state = carPlayState()
        state.adopt(ProjectionLaunchTarget(CarPlayConnectionMethods.USB, ProjectionLaunchTrigger.USB_ATTACH))
        state.configure(ConnectionMethodKind.USB, ProjectionLaunchTrigger.USB_ATTACH)
        state.pauseForHomeSelection()
        assertFalse(state.usbLaunch)
        assertFalse(state.startRequested)
        assertTrue(state.pausedByUser)
        assertEquals(CarPlayConnectionMethods.WIRELESS, state.effectiveMethod(testProjectionSettings()))
    }

    @Test
    fun settingsLaunchNeverRequestsAConnection() {
        for (kind in ConnectionMethodKind.entries) {
            val state = carPlayState()
            state.configure(kind, ProjectionLaunchTrigger.USER_SETTINGS)
            assertFalse(state.startRequested)
            assertFalse(state.wirelessStartRequested)
        }
    }

    @Test
    fun userOpenWirelessWaitsWithoutRequestingAStart() {
        val state = carPlayState()

        state.configure(
            kind = ConnectionMethodKind.WIRELESS,
            trigger = ProjectionLaunchTrigger.USER_OPEN,
        )

        assertTrue(state.pausedByUser)
        assertFalse(state.wirelessStartRequested)
        assertFalse(state.usbLaunch)
    }

    @Test
    fun explicitWirelessLaunchRequestsStartUntilASessionAttaches() {
        val state = carPlayState()

        state.configure(
            kind = ConnectionMethodKind.WIRELESS,
            trigger = ProjectionLaunchTrigger.USER_START,
        )

        assertFalse(state.pausedByUser)
        assertTrue(state.wirelessStartRequested)

        state.markStartConsumed()

        assertFalse(state.pausedByUser)
        assertFalse(state.wirelessStartRequested)
    }

    @Test
    fun pauseAndRetryMoveBetweenExclusiveStartGates() {
        val state = carPlayState()
        state.configure(
            kind = ConnectionMethodKind.WIRELESS,
            trigger = ProjectionLaunchTrigger.WIRELESS_AUTO_START,
        )

        state.pause()

        assertTrue(state.pausedByUser)
        assertFalse(state.wirelessStartRequested)

        state.retry(ConnectionMethodKind.WIRELESS)

        assertFalse(state.pausedByUser)
        assertTrue(state.wirelessStartRequested)
    }

    @Test
    fun usbAttachOverridesRuntimeMethodWithoutChangingSavedProjection() {
        val projection = testProjectionSettings()
            .withMethod(CarPlayConnectionMethods.WIRELESS)
        val state = carPlayState()
        state.adopt(
            ProjectionLaunchTarget(
                CarPlayConnectionMethods.USB,
                ProjectionLaunchTrigger.USB_ATTACH,
            ),
        )

        assertTrue(state.usbLaunch)
        assertEquals(CarPlayConnectionMethods.USB, state.effectiveMethod(projection))
        assertEquals(
            CarPlayConnectionMethods.USB,
            state.projectionForDisplay(projection).methodKeyFor(ProtocolId("carplay")),
        )
        assertEquals(
            CarPlayConnectionMethods.WIRELESS,
            projection.methodKeyFor(ProtocolId("carplay")),
        )

        state.startFromHome(
            kind = ConnectionMethodKind.WIRELESS,
            startsOwnedProtocol = true,
        )

        assertFalse(state.usbLaunch)
        assertEquals(CarPlayConnectionMethods.WIRELESS, state.effectiveMethod(projection))
        assertTrue(state.wirelessStartRequested)
    }

    @Test
    fun foreignLaunchTargetIsRejected() {
        val state = carPlayState()

        assertThrows(IllegalArgumentException::class.java) {
            state.adopt(
                ProjectionLaunchTarget(
                    CarLifeConnectionMethods.USB,
                    ProjectionLaunchTrigger.USB_ATTACH,
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            state.adopt(
                ProjectionLaunchTarget(
                    CarPlayConnectionMethods.WIRELESS,
                    ProjectionLaunchTrigger.USB_ATTACH,
                ),
            )
        }
    }

    private fun carPlayState() = ProtocolConnectionStartState(
        protocolId = com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID,
        usbMethod = CarPlayConnectionMethods.USB,
    )
}
