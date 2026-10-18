package com.geekplay

import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.application.ProjectionPhase
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionStartDecision
import com.geekplay.projection.ConnectionStartRejection
import com.geekplay.ui.host.evaluateStart
import com.geekplay.ui.host.HostConnectionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostConnectionUiStateMapperTest {
    @Test
    fun carLifeMethodsExposeIndependentInitiationRoles() {
        val state = snapshot(
            carLifeWifiDirectAvailable = true,
            carLifeHotspotAvailable = true,
        ).toUiState()
        assertEquals(
            ConnectionInitiation.SELECT_DEVICE,
            state.capability(CarLifeConnectionMethods.WIFI_DIRECT)?.initiation,
        )
        assertEquals(
            ConnectionInitiation.WAIT_FOR_PHONE,
            state.capability(CarLifeConnectionMethods.HOTSPOT)?.initiation,
        )
        val carPlay = requireNotNull(
            state.capability(CarPlayConnectionMethods.WIRELESS),
        )
        assertEquals(ConnectionInitiation.SELECT_DEVICE, carPlay.initiation)
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.DEVICE_REQUIRED),
            state.evaluateStart(carPlay, null),
        )
        assertEquals(
            ConnectionInitiation.USB_ATTACH,
            requireNotNull(state.capability(CarLifeConnectionMethods.USB)).initiation,
        )
    }

    @Test
    fun carLifeWifiDirectRequiresAnExplicitOfferedTarget() {
        val state = snapshot(carLifeWifiDirectAvailable = true).toUiState()
        val capability = requireNotNull(
            state.capability(CarLifeConnectionMethods.WIFI_DIRECT),
        )
        assertEquals(ConnectionInitiation.SELECT_DEVICE, capability.initiation)
        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.DEVICE_NOT_OFFERED),
            state.evaluateStart(capability, "remembered-but-not-offered"),
        )
    }

    @Test
    fun idleStateAllowsConnectWithoutClaimingAnActiveMode() {
        val state = snapshot().toUiState()

        assertEquals(HostConnectionPhase.IDLE, state.phase)
        assertTrue(state.connectEnabled)
        assertFalse(state.disconnectEnabled)
        assertNull(state.activeMethod)
    }

    @Test
    fun activeStreamAllowsReturnAndDisconnectButLocksSelection() {
        val state = snapshot(
            applicationPhase = ProjectionPhase.RUNNING,
            hasSession = true,
            screenStreamActive = true,
        ).toUiState()

        assertEquals(HostConnectionPhase.CONNECTED, state.phase)
        assertFalse(state.connectEnabled)
        assertTrue(state.disconnectEnabled)
        assertTrue(state.returnToProjectionEnabled)
        assertEquals(CarPlayConnectionMethods.WIRELESS, state.activeMethod)
    }

    @Test
    fun stoppingStateExposesNoConflictingCommand() {
        val state = snapshot(
            applicationPhase = ProjectionPhase.STOPPING,
            hasSession = true,
            stopInProgress = true,
        ).toUiState()

        assertEquals(HostConnectionPhase.STOPPING, state.phase)
        assertFalse(state.connectEnabled)
        assertFalse(state.disconnectEnabled)
        assertFalse(state.returnToProjectionEnabled)
    }

    @Test
    fun carLifeMethodAvailabilityIsIndependent() {
        val state = snapshot(
            carLifeWifiDirectAvailable = true,
            carLifeHotspotAvailable = false,
        ).toUiState()
        val wifiDirect = requireNotNull(
            state.capability(CarLifeConnectionMethods.WIFI_DIRECT),
        )
        val hotspot = requireNotNull(
            state.capability(CarLifeConnectionMethods.HOTSPOT),
        )

        assertTrue(wifiDirect.available)
        assertFalse(hotspot.available)
    }

    @Test
    fun wiredProtocolsCanBeDisabledIndependentlyForChargeOnlyUse() {
        val state = snapshot(
            wiredCarPlayEnabled = false,
            wiredCarLifeEnabled = true,
        ).toUiState()

        assertFalse(
            requireNotNull(state.capability(CarPlayConnectionMethods.USB)).available,
        )
        assertTrue(
            requireNotNull(state.capability(CarLifeConnectionMethods.USB)).available,
        )
    }

    private fun snapshot(
        applicationPhase: ProjectionPhase = ProjectionPhase.IDLE,
        hasSession: Boolean = false,
        screenStreamActive: Boolean = false,
        stopInProgress: Boolean = false,
        carLifeWifiDirectAvailable: Boolean = false,
        carLifeHotspotAvailable: Boolean = false,
        wiredCarPlayEnabled: Boolean = true,
        wiredCarLifeEnabled: Boolean = true,
    ): HostConnectionRuntimeSnapshot =
        HostConnectionRuntimeSnapshot(
            method = CarPlayConnectionMethods.WIRELESS,
            applicationPhase = applicationPhase,
            hasSession = hasSession,
            screenStreamActive = screenStreamActive,
            stopInProgress = stopInProgress,
            requiresAttention = false,
            status = "Waiting",
            capabilities = HostProtocolCatalog.registrations.capabilities(
                context = org.robolectric.RuntimeEnvironment.getApplication(),
                settings = testProductSettings(
                    projection = testProjectionSettings()
                        .withMethodEnabled(
                            CarPlayConnectionMethods.USB,
                            wiredCarPlayEnabled,
                        )
                        .withMethodEnabled(
                            CarLifeConnectionMethods.USB,
                            wiredCarLifeEnabled,
                        ),
                ).withNetwork(
                    CarLifeConnectionMethods.HOTSPOT,
                    ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.MANUAL,
                        manualHotspotSsid =
                            if (carLifeHotspotAvailable) "Head Unit" else "",
                        manualHotspotPassphrase =
                            if (carLifeHotspotAvailable) "password" else "",
                        manualHotspotSecurity = ManualHotspotSecurity.WPA2,
                    ),
                ),
                wiredDisabledReason = "disabled",
                wirelessDisabledReason = "disabled",
                runtimeEvidence = mapOf(
                    CarLifeConnectionMethods.WIFI_DIRECT to HostMethodAvailability(
                        available = carLifeWifiDirectAvailable,
                        reason = "Wi-Fi Direct is unavailable".takeUnless {
                            carLifeWifiDirectAvailable
                        },
                    ),
                    CarLifeConnectionMethods.HOTSPOT to HostMethodAvailability(
                        available = carLifeHotspotAvailable,
                        reason = "Hotspot settings are incomplete".takeUnless {
                            carLifeHotspotAvailable
                        },
                    ),
                ),
            ),
        )
}
