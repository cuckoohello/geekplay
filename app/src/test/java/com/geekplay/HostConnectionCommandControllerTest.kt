package com.geekplay

import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionDiscoveryUiState
import com.geekplay.ui.host.HostConnectionUiState
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostConnectionCommandControllerTest {
    private val method = ConnectionMethodKey(
        ProtocolId("carlife"),
        ConnectionMethodId("wifi-direct"),
    )
    private val target = ConnectionDiscoveryTarget(
        id = ConnectionTargetId("phone"),
        deviceName = "Phone",
        origin = ConnectionTargetOrigin.PAIRED_BLUETOOTH,
    )

    @Test
    fun readyCommandPersistsExactTargetAndProducesExactMethodSettings() {
        val provider = FakeProvider(method, listOf(target))
        val discovery = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )
        val controller = controller(discovery)
        val state = state(listOf(target))

        val result = controller.prepareStart(
            HostConnectionCommand.Start(method, target.id.value),
            state,
            testProjectionSettings(),
        ) as PrepareHostConnectionResult.Ready

        assertEquals(method, result.capability.methodKey)
        assertEquals(method.protocol, result.settings.projection.selectedProtocol)
        assertEquals(method.method, result.settings.projection.methodFor(method.protocol))
        assertEquals(
            WirelessHotspotMode.WIFI_P2P,
            result.settings.networkFor(method).wirelessHotspotMode,
        )
        assertEquals(target.id, provider.selected)
    }

    @Test
    fun protocolSelectionChangesOnlyProtocolIdentity() {
        val controller = controller(
            ConnectionDiscoveryController(emptyList(), Executor(Runnable::run)),
        )
        val carPlay = com.geekplay.protocol.carplay.CarPlayConnectionMethods.WIRELESS
        val carLife = CarLifeConnectionMethods.WIFI_DIRECT
        val original = testProductSettings(
            projection = testProjectionSettings()
                .withMethod(carPlay)
                .withMethod(carLife)
                .withProtocol(carPlay.protocol),
        )
        val result = controller.prepareProtocolSelection(
            protocolId = carLife.protocol,
            state = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = carPlay.protocol,
                        kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = carPlay,
                    ),
                    testHostConnectionCapability(
                        protocol = carLife.protocol,
                        kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = carLife,
                    ),
                ),
            ),
            settings = original,
        ) as PrepareHostConnectionResult.Ready

        assertEquals(carLife.protocol, result.settings.projection.selectedProtocol)
        assertEquals(carPlay.method, result.settings.projection.methodFor(carPlay.protocol))
        assertEquals(carLife.method, result.settings.projection.methodFor(carLife.protocol))
    }

    @Test
    fun staleTargetIsRejectedWithoutChangingTheAutomaticSingleSelectionOrSettings() {
        val provider = FakeProvider(method, listOf(target))
        val discovery = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )
        val controller = controller(discovery)
        val original = testProjectionSettings(
            selectedMethodByProtocol = mapOf(
                ProtocolId("carplay") to ConnectionMethodId("bluetooth-bootstrap"),
                ProtocolId("carlife") to ConnectionMethodId("wifi-direct"),
            ),
        )

        val result = controller.prepareStart(
            HostConnectionCommand.Start(method, "stale"),
            state(listOf(target)),
            original,
        )

        assertEquals(
            PrepareHostConnectionResult.Rejected(
                HostConnectionCommandRejection.DEVICE_NOT_OFFERED,
            ),
            result,
        )
        assertEquals(target.id, provider.selected)
        assertEquals(1, provider.persistCalls)
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            original.methodFor(ProtocolId("carlife")),
        )
    }

    @Test
    fun busyOrUnregisteredMethodNeverChangesTheAutomaticSingleSelection() {
        val provider = FakeProvider(method, listOf(target))
        val discovery = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )
        val controller = controller(discovery)

        val busy = controller.prepareStart(
            HostConnectionCommand.Start(method, target.id.value),
            state(listOf(target)).copy(connectEnabled = false),
            testProjectionSettings(),
        )
        val unknown = controller.prepareStart(
            HostConnectionCommand.Start(
                ConnectionMethodKey(ProtocolId("hicar"), ConnectionMethodId("wireless")),
                "phone",
            ),
            state(listOf(target)),
            testProjectionSettings(),
        )

        assertEquals(
            PrepareHostConnectionResult.Rejected(
                HostConnectionCommandRejection.RESOURCES_OWNED,
            ),
            busy,
        )
        assertEquals(
            PrepareHostConnectionResult.Rejected(
                HostConnectionCommandRejection.METHOD_NOT_OFFERED,
            ),
            unknown,
        )
        assertEquals(target.id, provider.selected)
        assertEquals(1, provider.persistCalls)
    }

    @Test
    fun passiveMethodNeverPersistsDeviceSelection() {
        val passive = CarLifeConnectionMethods.HOTSPOT
        val controller = controller(
            ConnectionDiscoveryController(emptyList(), Executor(Runnable::run)),
        )
        val capability = testHostConnectionCapability(
            protocol = ProtocolId("carlife"),
            kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = passive,
            initiation = com.geekplay.projection.ConnectionInitiation.WAIT_FOR_PHONE,
        )

        val result = controller.prepareStart(
            HostConnectionCommand.Start(passive),
            HostConnectionUiState(capabilities = listOf(capability)),
            testProjectionSettings(),
        )

        assertTrue(result is PrepareHostConnectionResult.Ready)
        result as PrepareHostConnectionResult.Ready
        assertEquals(
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            result.settings.networkFor(passive).wirelessHotspotMode,
        )
    }

    @Test
    fun startPreparationGetsNetworkModesFromComposition() {
        val passive = CarLifeConnectionMethods.HOTSPOT
        val controller = HostConnectionCommandController(
            discovery = ConnectionDiscoveryController(emptyList(), Executor(Runnable::run)),
            registrations = HostProtocolCatalog.registrations,
            availableNetworkModes = { listOf(WirelessHotspotMode.MANUAL) },
        )
        val capability = testHostConnectionCapability(
            protocol = passive.protocol,
            kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = passive,
            initiation = com.geekplay.projection.ConnectionInitiation.WAIT_FOR_PHONE,
        )

        val result = controller.prepareStart(
            intent = HostConnectionCommand.Start(passive),
            state = HostConnectionUiState(capabilities = listOf(capability)),
            settings = testProductSettings(
                projection = testProjectionSettings(),
                networkSettingsByMethod = mapOf(
                    passive to ProjectionNetworkSettings(
                        wirelessHotspotMode = WirelessHotspotMode.MANUAL,
                        manualHotspotSsid = "Head Unit",
                        manualHotspotPassphrase = "password",
                        manualHotspotSecurity = ManualHotspotSecurity.WPA2,
                    ),
                ),
            ),
        ) as PrepareHostConnectionResult.Ready

        assertEquals(
            WirelessHotspotMode.MANUAL,
            result.settings.networkFor(passive).wirelessHotspotMode,
        )
    }

    private fun HostConnectionCommandController.prepareStart(
        intent: HostConnectionCommand.Start,
        state: HostConnectionUiState,
        projection: ProjectionSettings,
    ): PrepareHostConnectionResult =
        prepareStart(
            intent = intent,
            state = state,
            settings = testProductSettings(projection = projection),
        )

    private fun controller(
        discovery: ConnectionDiscoveryController,
    ): HostConnectionCommandController =
        HostConnectionCommandController(
            discovery = discovery,
            registrations = HostProtocolCatalog.registrations,
            availableNetworkModes = {
                listOf(
                    WirelessHotspotMode.WIFI_P2P,
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                    WirelessHotspotMode.MANUAL,
                )
            },
        )

    private fun state(
        targets: List<ConnectionDiscoveryTarget>,
    ): HostConnectionUiState =
        HostConnectionUiState(
            capabilities = listOf(
                testHostConnectionCapability(
                    protocol = method.protocol,
                    kind = com.geekplay.projection.ConnectionMethodKind.WIRELESS,
                    available = true,
                    methodKey = method,
                    initiation =
                        com.geekplay.projection.ConnectionInitiation.SELECT_DEVICE,
                ),
            ),
            discovery = HostConnectionDiscoveryUiState(
                candidates = targets.map {
                    com.geekplay.ui.host.HostWirelessProjectionCandidate(
                        id = it.id.value,
                        name = it.deviceName,
                        detail = "",
                        methodKey = method,
                    )
                },
                selectedCandidateIds = mapOf(method to target.id.value),
            ),
        )

    private class FakeProvider(
        override val method: ConnectionMethodKey,
        private val targets: List<ConnectionDiscoveryTarget>,
    ) : ConnectionDiscoveryProvider {
        var selected: ConnectionTargetId? = null
        var persistCalls = 0

        override fun cachedTargets(): List<ConnectionDiscoveryTarget> = targets
        override fun selectedTarget(): ConnectionTargetId? = selected
        override fun discover(
            isCancelled: () -> Boolean,
        ): com.geekplay.application.ConnectionDiscoveryOutcome =
            com.geekplay.application.ConnectionDiscoveryOutcome.Completed(targets)

        override fun persistSelection(target: ConnectionTargetId?) {
            persistCalls += 1
            selected = target
        }
    }
}
