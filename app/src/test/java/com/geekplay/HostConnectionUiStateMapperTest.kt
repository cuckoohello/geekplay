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
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.ui.host.evaluateStart
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionHomeResolver
import com.geekplay.ui.host.HostConnectionDiscoveryUiState
import com.geekplay.ui.host.HostUiState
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
    fun aManualNetworkRetryShowsFailureWithoutGivingUpRuntimeOwnership() {
        val method = CarPlayConnectionMethods.WIRELESS
        val failed = HostProtocolConnectionSnapshot(
            method = method, applicationPhase = ProjectionPhase.RUNNING,
            hasSession = true, screenStreamActive = false, stopInProgress = false,
            requiresAttention = true, status = "Network setup timed out", retryAvailable = true,
            problem = ProjectionProblem(method.protocol, ProjectionProblemCategory.NETWORK, "network.prepare-timeout", retryable = true),
        )
        val state = failed.toUiState(snapshot().capabilities, HostConnectionDiscoveryUiState())
        assertEquals(HostConnectionPhase.FAILED, state.phase)
        assertEquals(method, state.failedMethod)
        assertEquals(method, state.activeMethod)
        assertFalse(state.connectEnabled)
        assertTrue(state.disconnectEnabled)
        val recovering = failed.copy(applicationPhase = ProjectionPhase.RECOVERING)
            .toUiState(snapshot().capabilities, HostConnectionDiscoveryUiState())
        assertEquals(HostConnectionPhase.CONNECTING, recovering.phase)
    }

    @Test
    fun failedUsbAttemptRetainsItsIdentityWithoutClaimingAnActiveSession() {
        val saved = testProjectionSettings().withMethod(CarPlayConnectionMethods.WIRELESS)
        val start = ProtocolConnectionStartState(CarPlayConnectionMethods.USB.protocol, CarPlayConnectionMethods.USB)
        start.adopt(ProjectionLaunchTarget(CarPlayConnectionMethods.USB, ProjectionLaunchTrigger.USB_ATTACH))
        start.pause()
        val state = HostProtocolConnectionSnapshot(
            method = start.effectiveMethod(saved), applicationPhase = ProjectionPhase.IDLE,
            hasSession = false, screenStreamActive = false, stopInProgress = false,
            requiresAttention = true, status = "VPN consent denied", retryAvailable = true,
        ).toUiState(snapshot().capabilities, HostConnectionDiscoveryUiState())

        assertNull(state.activeMethod)
        assertEquals(CarPlayConnectionMethods.USB, state.failedMethod)
        assertTrue(state.connectEnabled)
        val model = requireNotNull(HostConnectionHomeResolver.resolve(
            HostUiState(false, false, false, start.projectionForDisplay(saved), state), "USB disabled",
        ))
        assertEquals(start.effectiveMethod(saved), model.methodKey)
        assertEquals(state.capability(CarPlayConnectionMethods.USB)?.connectionDisplayName, model.identityLabel)
    }

    @Test
    fun carLifeMethodsExposeIndependentInitiationRoles() {
        val state = snapshot(
            carLifeWifiDirectAvailable = true,
            carLifeHotspotAvailable = true,
        )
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
        val state = snapshot(carLifeWifiDirectAvailable = true)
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
        val state = snapshot()

        assertEquals(HostConnectionPhase.IDLE, state.phase)
        assertTrue(state.connectEnabled)
        assertFalse(state.disconnectEnabled)
        assertNull(state.activeMethod)
        assertNull(state.failedMethod)
    }

    @Test
    fun activeStreamAllowsReturnAndDisconnectButLocksSelection() {
        val state = snapshot(
            applicationPhase = ProjectionPhase.RUNNING,
            hasSession = true,
            screenStreamActive = true,
        )

        assertEquals(HostConnectionPhase.CONNECTED, state.phase)
        assertFalse(state.connectEnabled)
        assertTrue(state.disconnectEnabled)
        assertTrue(state.returnToProjectionEnabled)
        assertEquals(CarPlayConnectionMethods.WIRELESS, state.activeMethod)
        assertNull(state.failedMethod)
    }

    @Test
    fun stoppingStateExposesNoConflictingCommand() {
        val state = snapshot(
            applicationPhase = ProjectionPhase.STOPPING,
            hasSession = true,
            stopInProgress = true,
        )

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
        )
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
        )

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
    ): com.geekplay.ui.host.HostConnectionUiState {
        val capabilities = HostProtocolCatalog.registrations.capabilities(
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
                    wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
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
        )
        return HostProtocolConnectionSnapshot(
            method = CarPlayConnectionMethods.WIRELESS,
            applicationPhase = applicationPhase,
            hasSession = hasSession,
            screenStreamActive = screenStreamActive,
            stopInProgress = stopInProgress,
            requiresAttention = false,
            status = "Waiting",
        ).toUiState(
            capabilities = capabilities,
            discovery = com.geekplay.ui.host.HostConnectionDiscoveryUiState(),
        )
    }
}
