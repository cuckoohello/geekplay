package com.geekplay

import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostSettingsCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSettingsCommandControllerTest {
    private val controller = HostSettingsCommandController(
        registrations = HostProtocolCatalog.registrations,
        availableNetworkModes = {
            listOf(
                WirelessHotspotMode.WIFI_P2P,
                WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            )
        },
    )

    @Test
    fun policyEditsRequireAnOpenTransactionAndAnIdleConnection() {
        val state = HostConnectionUiState(
            capabilities = carLifeCapabilities(),
            connectEnabled = false,
            disconnectEnabled = true,
        )
        val baseline = testProductSettings()
        val command = HostSettingsCommand.SetProtocolEnabled(
            ProtocolId("carlife"),
            false,
        )

        assertEquals(
            PrepareHostSettingsResult.Rejected(
                HostSettingsCommandRejection.EDIT_TRANSACTION_REQUIRED,
            ),
            controller.prepare(command, state, baseline, editing = false),
        )

        assertEquals(
            PrepareHostSettingsResult.Rejected(HostSettingsCommandRejection.SESSION_LOCKED),
            controller.prepare(command, state, baseline, editing = true),
        )

        val ready = controller.prepare(
            command = command,
            state = state.copy(connectEnabled = true, disconnectEnabled = false),
            settings = baseline,
            editing = true,
        ) as PrepareHostSettingsResult.Ready

        assertFalse(ready.settings.projection.isProtocolEnabled(ProtocolId("carlife")))
    }

    @Test
    fun wirelessPolicyChangesEveryWirelessMethodWithoutChangingUsb() {
        val ready = controller.prepare(
            command = HostSettingsCommand.SetConnectionKindEnabled(
                protocolId = ProtocolId("carlife"),
                kind = ConnectionMethodKind.WIRELESS,
                enabled = false,
            ),
            state = HostConnectionUiState(capabilities = carLifeCapabilities()),
            settings = testProductSettings(),
            editing = true,
        ) as PrepareHostSettingsResult.Ready

        assertTrue(
            ready.settings.projection.isMethodEnabled(CarLifeConnectionMethods.USB),
        )
        assertFalse(
            ready.settings.projection.isMethodEnabled(CarLifeConnectionMethods.WIFI_DIRECT),
        )
        assertFalse(
            ready.settings.projection.isMethodEnabled(CarLifeConnectionMethods.HOTSPOT),
        )
    }

    @Test
    fun inactiveProtocolModeEditPreservesTheHomeProtocolSelection() {
        val baseline = testProductSettings()
        val targetNetwork = ProjectionNetworkSettings(
            wirelessHotspotMode = WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
        )
        val ready = controller.prepare(
            command = HostSettingsCommand.ChangeConnectionPreferences(
                methodKey = CarLifeConnectionMethods.HOTSPOT,
                network = targetNetwork,
            ),
            state = HostConnectionUiState(capabilities = carLifeCapabilities()),
            settings = baseline,
            editing = true,
        ) as PrepareHostSettingsResult.Ready

        assertEquals(
            baseline.projection.selectedProtocol,
            ready.settings.projection.selectedProtocol,
        )
        assertEquals(
            CarLifeConnectionMethods.HOTSPOT.method,
            ready.settings.projection.methodFor(ProtocolId("carlife")),
        )
        assertEquals(
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            ready.settings.networkFor(CarLifeConnectionMethods.HOTSPOT)
                .wirelessHotspotMode,
        )
    }

    @Test
    fun unavailableRuntimeMethodCanStillBeConfiguredForTheNextSession() {
        val baseline = testProductSettings()
        val unavailable = carLifeCapabilities().map { capability ->
            if (capability.methodKey == CarLifeConnectionMethods.HOTSPOT) {
                capability.copy(
                    available = false,
                    unavailableReason = "Hotspot backend is not ready.",
                )
            } else {
                capability
            }
        }

        val ready = controller.prepare(
            command = HostSettingsCommand.ChangeConnectionPreferences(
                methodKey = CarLifeConnectionMethods.HOTSPOT,
                network = ProjectionNetworkSettings(
                    wirelessHotspotMode = WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                ),
            ),
            state = HostConnectionUiState(capabilities = unavailable),
            settings = baseline,
            editing = true,
        ) as PrepareHostSettingsResult.Ready

        assertEquals(
            CarLifeConnectionMethods.HOTSPOT.method,
            ready.settings.projection.methodFor(ProtocolId("carlife")),
        )
    }

    @Test
    fun unknownProtocolAndConnectionKindAreRejectedWithoutMutation() {
        val state = HostConnectionUiState(capabilities = carLifeCapabilities())
        val baseline = testProductSettings()

        assertEquals(
            PrepareHostSettingsResult.Rejected(
                HostSettingsCommandRejection.PROTOCOL_NOT_OFFERED,
            ),
            controller.prepare(
                HostSettingsCommand.SetProtocolEnabled(
                    ProtocolId("hicar"),
                    false,
                ),
                state,
                baseline,
                editing = true,
            ),
        )
        assertEquals(
            PrepareHostSettingsResult.Rejected(
                HostSettingsCommandRejection.CONNECTION_KIND_NOT_OFFERED,
            ),
            controller.prepare(
                HostSettingsCommand.SetConnectionKindEnabled(
                    ProtocolId("hicar"),
                    ConnectionMethodKind.WIRELESS,
                    false,
                ),
                state,
                baseline,
                editing = true,
            ),
        )
    }

    private fun carLifeCapabilities() = listOf(
        testHostConnectionCapability(
            protocol = ProtocolId("carlife"),
            kind = ConnectionMethodKind.USB,
            available = true,
            methodKey = CarLifeConnectionMethods.USB,
            initiation = ConnectionInitiation.USB_ATTACH,
        ),
        testHostConnectionCapability(
            protocol = ProtocolId("carlife"),
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = CarLifeConnectionMethods.WIFI_DIRECT,
        ),
        testHostConnectionCapability(
            protocol = ProtocolId("carlife"),
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = CarLifeConnectionMethods.HOTSPOT,
            initiation = ConnectionInitiation.WAIT_FOR_PHONE,
        ),
    )
}
