package com.geekplay

import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeConnectionStartStateTest {
    @Test
    fun userOpenWirelessWaitsWithoutRequestingAStart() {
        val state = carLifeState()

        state.configure(
            kind = ConnectionMethodKind.WIRELESS,
            trigger = ProjectionLaunchTrigger.USER_OPEN,
        )

        assertTrue(state.pausedByUser)
        assertFalse(state.wirelessStartRequested)
        assertFalse(state.usbLaunch)
    }

    @Test
    fun explicitWirelessLaunchRequestsExactlyOneStart() {
        val state = carLifeState()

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
    fun pauseCancelsAPendingWirelessStart() {
        val state = carLifeState()
        state.configure(
            kind = ConnectionMethodKind.WIRELESS,
            trigger = ProjectionLaunchTrigger.WIRELESS_AUTO_START,
        )

        state.pause()

        assertTrue(state.pausedByUser)
        assertFalse(state.wirelessStartRequested)
    }

    @Test
    fun retryResumesOnlyWirelessStarts() {
        val state = carLifeState()
        state.pause()

        state.retry(ConnectionMethodKind.WIRELESS)
        assertTrue(state.wirelessStartRequested)
        assertFalse(state.pausedByUser)

        state.retry(ConnectionMethodKind.USB)
        assertFalse(state.wirelessStartRequested)
        assertFalse(state.pausedByUser)
    }

    @Test
    fun usbAttachOverridesRuntimeMethodWithoutChangingSavedProjection() {
        val projection = testProjectionSettings()
            .withMethod(CarLifeConnectionMethods.HOTSPOT)
        val state = carLifeState()
        state.adopt(
            ProjectionLaunchTarget(
                CarLifeConnectionMethods.USB,
                ProjectionLaunchTrigger.USB_ATTACH,
            ),
        )

        assertTrue(state.usbLaunch)
        assertEquals(CarLifeConnectionMethods.USB, state.effectiveMethod(projection))
        assertEquals(
            CarLifeConnectionMethods.USB,
            state.projectionForDisplay(projection).methodKeyFor(ProtocolId("carlife")),
        )
        assertEquals(
            CarLifeConnectionMethods.HOTSPOT,
            projection.methodKeyFor(ProtocolId("carlife")),
        )

        state.startFromHome(
            kind = ConnectionMethodKind.WIRELESS,
            startsOwnedProtocol = true,
        )

        assertFalse(state.usbLaunch)
        assertEquals(CarLifeConnectionMethods.HOTSPOT, state.effectiveMethod(projection))
        assertTrue(state.wirelessStartRequested)
    }

    @Test
    fun foreignLaunchTargetIsRejected() {
        val state = carLifeState()

        assertThrows(IllegalArgumentException::class.java) {
            state.adopt(
                ProjectionLaunchTarget(
                    CarLifeConnectionMethods.USB.copy(
                        protocol = ProtocolId("future"),
                    ),
                    ProjectionLaunchTrigger.USB_ATTACH,
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            state.adopt(
                ProjectionLaunchTarget(
                    CarLifeConnectionMethods.HOTSPOT,
                    ProjectionLaunchTrigger.USB_ATTACH,
                ),
            )
        }
    }

    private fun carLifeState() = ProtocolConnectionStartState(
        protocolId = com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID,
        usbMethod = CarLifeConnectionMethods.USB,
    )
}
