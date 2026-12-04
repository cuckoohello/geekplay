package com.geekplay

import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolDescriptor
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostProtocolSwitchTest {
    @Test
    fun resolvesAnyRegisteredDestinationWithoutPeerProtocolBranches() {
        val current = ProtocolId("current")
        val future = ProtocolId("hicar")
        val catalog = catalog(listOf(current, future))
        val settings = ProjectionSettings(
            selectedProtocol = future,
            selectedMethodByProtocol = mapOf(
                current to ConnectionMethodId("wireless"),
                future to ConnectionMethodId("usb"),
            ),
        )

        assertEquals(
            HostConnectionDestinationDecision.Switch(
                ProjectionLaunchTarget(
                    ConnectionMethodKey(future, ConnectionMethodId("usb")),
                    ProjectionLaunchTrigger.USER_START,
                ),
            ),
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = ConnectionMethodKey(
                    current,
                    ConnectionMethodId("wireless"),
                ),
                projection = settings,
                trigger = ProjectionLaunchTrigger.USER_START,
            ),
        )
    }

    @Test
    fun staysForCurrentProtocolAndRejectsUnavailableDestination() {
        val current = ProtocolId("current")
        val future = ProtocolId("hicar")
        val catalog = catalog(listOf(current))

        assertEquals(
            HostConnectionDestinationDecision.Stay,
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = ConnectionMethodKey(
                    current,
                    ConnectionMethodId("wireless"),
                ),
                projection = ProjectionSettings(
                    selectedProtocol = current,
                    selectedMethodByProtocol =
                        mapOf(current to ConnectionMethodId("wireless")),
                ),
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            ),
        )
        assertEquals(
            HostConnectionDestinationDecision.Unavailable(future),
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = ConnectionMethodKey(
                    current,
                    ConnectionMethodId("wireless"),
                ),
                projection = ProjectionSettings(
                    selectedProtocol = future,
                    selectedMethodByProtocol = mapOf(
                        current to ConnectionMethodId("wireless"),
                        future to ConnectionMethodId("usb"),
                    ),
                ),
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            ),
        )
    }

    @Test
    fun disabledProtocolOrSelectedMethodCannotProduceALaunchTarget() {
        val current = ProtocolId("current")
        val future = ProtocolId("hicar")
        val catalog = catalog(listOf(current, future))
        val method = ConnectionMethodKey(future, ConnectionMethodId("usb"))
        val baseline = ProjectionSettings(
            selectedProtocol = future,
            selectedMethodByProtocol = mapOf(
                current to ConnectionMethodId("wireless"),
                future to method.method,
            ),
        )

        val disabledProtocol = baseline.withProtocolEnabled(future, false)
        assertEquals(current, disabledProtocol.selectedProtocol)
        assertNull(catalog.launchTarget(future, disabledProtocol, ProjectionLaunchTrigger.USER_START))
        assertEquals(
            HostConnectionDestinationDecision.Stay,
            controller(catalog).resolveDestination(
                current, ConnectionMethodKey(current, ConnectionMethodId("wireless")),
                disabledProtocol, ProjectionLaunchTrigger.USER_START,
            ),
        )
        assertEquals(
            HostConnectionDestinationDecision.Unavailable(future),
            controller(catalog).resolveDestination(
                current, ConnectionMethodKey(current, ConnectionMethodId("wireless")),
                baseline.withMethodEnabled(method, false), ProjectionLaunchTrigger.USER_START,
            ),
        )
    }

    @Test
    fun allProtocolsOffCanOpenTheHomeButCannotStartProjection() {
        val current = ProtocolId("current")
        val future = ProtocolId("hicar")
        val catalog = catalog(listOf(current, future))
        val settings = ProjectionSettings(
            selectedProtocol = future,
            selectedMethodByProtocol = mapOf(
                current to ConnectionMethodId("wireless"),
                future to ConnectionMethodId("usb"),
            ),
            protocolEnabledOverrides = mapOf(current to false, future to false),
        )

        assertEquals(
            ProjectionLaunchTarget(ConnectionMethodKey(future, ConnectionMethodId("usb")), ProjectionLaunchTrigger.USER_OPEN),
            catalog.launchTarget(future, settings, ProjectionLaunchTrigger.USER_OPEN),
        )
        for (protocol in listOf(current, future)) {
            assertNull(catalog.launchTarget(protocol, settings, ProjectionLaunchTrigger.USER_START))
        }
    }

    @Test
    fun sameProtocolSwitchesOnlyWhenAnOwnedSessionUsesAnotherExactMethod() {
        val current = ProtocolId("current")
        val catalog = HostProtocolRegistrationCatalog(
            listOf(
                HostProtocolIntegration(
                    host = object : HostProtocolRegistration {
                        override val descriptor = ProtocolDescriptor(
                            current,
                            listOf(
                                ConnectionMethodDescriptor(
                                    ConnectionMethodId("wireless"),
                                    ConnectionMethodKind.WIRELESS,
                                    ConnectionInitiation.SELECT_DEVICE,
                                ),
                                ConnectionMethodDescriptor(
                                    ConnectionMethodId("hotspot"),
                                    ConnectionMethodKind.WIRELESS,
                                    ConnectionInitiation.WAIT_FOR_PHONE,
                                ),
                            ),
                        )

                        override fun createCoordinator(
                            activity: ProjectionHostActivity,
                        ): HostProtocolCoordinator =
                            error("Not used by switch-decision tests")
                    },
                    runtime = TestHostProtocolRuntimeFactory(current),
                    freshInstallMethod = ConnectionMethodId("wireless"),
                ),
            ),
        )
        val hotspot = ConnectionMethodKey(current, ConnectionMethodId("hotspot"))
        val settings = ProjectionSettings(
            selectedProtocol = current,
            selectedMethodByProtocol =
                mapOf(current to hotspot.method),
        )

        assertEquals(
            HostConnectionDestinationDecision.Stay,
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = null,
                projection = settings,
                trigger = ProjectionLaunchTrigger.USER_START,
            ),
        )
        assertEquals(
            HostConnectionDestinationDecision.Stay,
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = hotspot,
                projection = settings,
                trigger = ProjectionLaunchTrigger.USER_START,
            ),
        )
        assertEquals(
            HostConnectionDestinationDecision.Switch(
                ProjectionLaunchTarget(
                    hotspot,
                    ProjectionLaunchTrigger.USER_START,
                ),
            ),
            controller(catalog).resolveDestination(
                currentProtocol = current,
                activeMethod = ConnectionMethodKey(
                    current,
                    ConnectionMethodId("wireless"),
                ),
                projection = settings,
                trigger = ProjectionLaunchTrigger.USER_START,
            ),
        )
    }

    private fun catalog(
        protocols: List<ProtocolId>,
    ): HostProtocolRegistrationCatalog =
        HostProtocolRegistrationCatalog(
            protocols.map { protocol ->
                val method =
                    if (protocol.value == "current") {
                        ConnectionMethodDescriptor(
                            ConnectionMethodId("wireless"),
                            ConnectionMethodKind.WIRELESS,
                            ConnectionInitiation.SELECT_DEVICE,
                        )
                    } else {
                        ConnectionMethodDescriptor(
                            ConnectionMethodId("usb"),
                            ConnectionMethodKind.USB,
                            ConnectionInitiation.USB_ATTACH,
                        )
                    }
                HostProtocolIntegration(
                    host = object : HostProtocolRegistration {
                        override val descriptor = ProtocolDescriptor(
                            protocol,
                            listOf(method),
                        )

                        override fun createCoordinator(
                            activity: ProjectionHostActivity,
                        ): HostProtocolCoordinator =
                            error("Not used by switch-decision tests")
                    },
                    runtime = TestHostProtocolRuntimeFactory(protocol),
                )
            },
        )

    private fun controller(
        catalog: HostProtocolRegistrationCatalog,
    ): HostConnectionCommandController =
        HostConnectionCommandController(
            discovery = ConnectionDiscoveryController(
                providers = emptyList(),
                worker = java.util.concurrent.Executor(Runnable::run),
            ),
            registrations = catalog,
            availableNetworkModes = { emptyList() },
        )
}
