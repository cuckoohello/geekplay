package com.geekplay

import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.network.WirelessBluetoothServiceEndpoints
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProtocolSettingsDecodeResult
import com.geekplay.configuration.ProtocolSettingsRegistration
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolDescriptor
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsKey
import com.geekplay.projection.ProtocolSettingsValue
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.ui.host.HostProtocolSettingsContribution
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsScreenModel
import com.geekplay.ui.host.HostProtocolSettingsSection
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.projection.runtime.ProjectionRuntimeKey
import com.geekplay.projection.runtime.ProjectionRuntimeRegistration
import com.geekplay.projection.runtime.ProjectionSession
import com.geekplay.projection.runtime.ProjectionSessionCloseResult
import com.geekplay.projection.runtime.ProjectionSessionIdentity
import com.geekplay.projection.runtime.ProjectionSessionLifecycleObserver
import com.geekplay.projection.runtime.ProjectionStartRequest
import com.geekplay.maintenance.ProjectionControllerChannels
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.HeadUnitProfile
import com.geekplay.vehicle.HeadUnitProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostProtocolCatalogTest {
    @Test
    fun carPlayWirelessDeclaresItsSelectableNetworkModes() {
        val wireless = HostProtocolCatalog.registrations.capabilities(
            context = RuntimeEnvironment.getApplication(),
            settings = testProductSettings(),
            wiredDisabledReason = "disabled",
            wirelessDisabledReason = "disabled",
        ).single { it.methodKey == CarPlayConnectionMethods.WIRELESS }

        assertEquals(
            setOf(
                WirelessHotspotMode.WIFI_P2P,
                WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            ),
            wireless.networkModes,
        )
        assertEquals(
            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
            wireless.setupAction,
        )
    }

    @Test
    fun dozensOfProtocolsComposeWithoutAProtocolSpecificCatalogBranch() {
        val integrations = (0 until 50).map { index ->
            val protocol = ProtocolId("protocol-$index")
            HostProtocolIntegration(
                host = object : HostProtocolRegistration {
                    override val descriptor = ProtocolDescriptor(
                        protocol,
                        listOf(
                            ConnectionMethodDescriptor(
                                ConnectionMethodId("method"),
                                ConnectionMethodKind.WIRELESS,
                                ConnectionInitiation.SELECT_DEVICE,
                            ),
                        ),
                    )

                    override fun createCoordinator(
                        activity: ProjectionHostActivity,
                    ): HostProtocolCoordinator =
                        error("Not used by catalog scale validation")
                },
                runtime = FakeRuntimeFactory(protocol),
            )
        }

        val catalog = HostProtocolRegistrationCatalog(integrations)

        assertEquals(50, catalog.catalog.protocols.size)
        integrations.forEach { integration ->
            assertEquals(
                integration.host,
                catalog.registration(integration.protocolId),
            )
        }
    }

    @Test
    fun dozensOfProtocolRuntimesComposeFromTheSameIntegrationAggregates() {
        val integrations = (0 until 50).map { index ->
            val protocol = ProtocolId("runtime-$index")
            val registration = object : HostProtocolRegistration {
                override val descriptor = ProtocolDescriptor(
                    protocol,
                    listOf(
                        ConnectionMethodDescriptor(
                            ConnectionMethodId("usb"),
                            ConnectionMethodKind.USB,
                            ConnectionInitiation.USB_ATTACH,
                        ),
                    ),
                )

                override fun createCoordinator(
                    activity: ProjectionHostActivity,
                ): HostProtocolCoordinator =
                    error("Not used by runtime scale validation")
            }
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(protocol),
            )
        }
        val catalog = HostProtocolRegistrationCatalog(integrations)
        val runtimeCatalog = catalog.runtimeCatalog(
            testRuntimeEnvironment(),
        )

        assertEquals(
            integrations.map(HostProtocolIntegration::protocolId),
            runtimeCatalog.registrations.map(ProjectionRuntimeRegistration::protocolId),
        )
    }

    @Test
    fun dozensOfProtocolSettingsDefaultsComposeFromTheirIntegrationAggregates() {
        val integrations = (0 until 50).map { index ->
            val protocol = ProtocolId("settings-$index")
            val registration = object : HostProtocolRegistration {
                override val descriptor = ProtocolDescriptor(
                    protocol,
                    listOf(
                        ConnectionMethodDescriptor(
                            ConnectionMethodId("usb"),
                            ConnectionMethodKind.USB,
                            ConnectionInitiation.USB_ATTACH,
                        ),
                    ),
                )

                override fun createCoordinator(
                    activity: ProjectionHostActivity,
                ): HostProtocolCoordinator =
                    error("Not used by protocol-settings scale validation")
            }
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(protocol),
                settings = FakeSettingsRegistration(protocol, index),
            )
        }
        val catalog = HostProtocolRegistrationCatalog(integrations)

        val defaults = catalog.freshInstallProtocolSettings(
            profile = HeadUnitProfiles.STANDARD_ANDROID,
            productIdentity = ProductIdentity("Test Product", "test-product"),
        )

        assertEquals(
            (0 until 50).toList(),
            integrations.map { integration ->
                defaults.require(
                    @Suppress("UNCHECKED_CAST")
                    (integration.settings as FakeSettingsRegistration).key,
                ).value
            },
        )
    }

    @Test
    fun shippedMaintenanceSupportComposesFromTheSameProtocolAggregates() {
        val catalog = HostProtocolCatalog.registrations.maintenanceSupportCatalog(
            RuntimeEnvironment.getApplication(),
        )

        assertEquals(
            setOf(ProtocolId("carplay"), ProtocolId("carlife")),
            catalog.supports.map { it.protocolId }.toSet(),
        )
        assertEquals(
            ProjectionControllerChannels.ACCESSORY_CONTROL,
            catalog.require(ProtocolId("carplay")).channel,
        )
        assertEquals(
            ProjectionControllerChannels.SERIAL_PORT,
            catalog.require(ProtocolId("carlife")).channel,
        )
        assertNull(catalog.find(ProtocolId("hicar")))
    }

    @Test
    fun shippedCatalogContainsOnlyExplicitlyImplementedMethods() {
        assertEquals(
            listOf("carplay", "carlife"),
            HostProtocolCatalog.catalog.protocols.map { it.id.value },
        )
        assertNull(
            HostProtocolCatalog.catalog.method(
                ConnectionMethodKey(
                    ProtocolId("android-auto"),
                    ConnectionMethodId("usb"),
                ),
            ),
        )
        HostProtocolCatalog.registrations.registrations.forEach { registration ->
            assertEquals(
                registration.descriptor.id,
                HostProtocolCatalog.registrations
                    .registration(registration.descriptor.id)
                    ?.descriptor
                    ?.id,
            )
        }
        HostProtocolCatalog.integrations.forEach { integration ->
            assertEquals(
                integration.protocolId,
                integration.host.protocolId,
            )
        }
        val carPlay = HostProtocolCatalog.integrations.single {
            it.protocolId == ProtocolId("carplay")
        }
        assertEquals(
            ProtocolId("carplay"),
            carPlay.settingsUi?.protocolId,
        )
        assertEquals(
            ProtocolId("carplay"),
            carPlay.settings?.protocolId,
        )
        val carLife = HostProtocolCatalog.integrations.single {
            it.protocolId == ProtocolId("carlife")
        }
        assertEquals(
            ProtocolId("carlife"),
            carLife.settingsUi?.protocolId,
        )
        assertEquals(
            ProtocolId("carlife"),
            carLife.settings?.protocolId,
        )
    }

    @Test
    fun freshInstallProjectionIsCompiledFromRegisteredProtocolDefaults() {
        val projection = HostProtocolCatalog.registrations.freshInstallProjection()

        assertEquals(ProtocolId("carplay"), projection.selectedProtocol)
        assertEquals(
            HostProtocolCatalog.registrations.registrations.associate { registration ->
                val integration = HostProtocolCatalog.integrations.single {
                    it.protocolId == registration.protocolId
                }
                registration.protocolId to integration.freshInstallMethod
            },
            projection.selectedMethodByProtocol,
        )
    }

    @Test
    fun freshInstallProjectionRequiresOneProviderOwnedDefaultProtocol() {
        val first = singleMethodIntegration(ProtocolId("first"))
        val second = singleMethodIntegration(ProtocolId("second"))

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolRegistrationCatalog(listOf(first, second))
                .freshInstallProjection()
        }
        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolRegistrationCatalog(
                listOf(
                    singleMethodIntegration(
                        ProtocolId("first"),
                        freshInstallDefault = true,
                    ),
                    singleMethodIntegration(
                        ProtocolId("second"),
                        freshInstallDefault = true,
                    ),
                ),
            ).freshInstallProjection()
        }

        val catalog = HostProtocolRegistrationCatalog(
            listOf(
                first,
                singleMethodIntegration(
                    ProtocolId("second"),
                    freshInstallDefault = true,
                ),
            ),
        )
        assertEquals(
            ProtocolId("second"),
            catalog.freshInstallProjection().selectedProtocol,
        )
    }

    @Test
    fun multiMethodProtocolMustDeclareItsFreshInstallMethod() {
        val protocol = ProtocolId("future")
        val registration = object : HostProtocolRegistration {
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("wireless"),
                        ConnectionMethodKind.WIRELESS,
                        ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            )

            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by registration validation")
        }

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(protocol),
            )
        }
    }

    @Test
    fun concreteCarLifeMethodsKeepIndependentInitiationRoles() {
        val capabilities = HostProtocolCatalog.registrations.capabilities(
            context = RuntimeEnvironment.getApplication(),
            settings = testProductSettings(),
            wiredDisabledReason = "disabled",
            wirelessDisabledReason = "disabled",
        )

        assertEquals(
            ConnectionInitiation.SELECT_DEVICE,
            capabilities.single {
                it.methodKey == CarLifeConnectionMethods.WIFI_DIRECT
            }.initiation,
        )
        assertEquals(
            ConnectionInitiation.WAIT_FOR_PHONE,
            capabilities.single {
                it.methodKey == CarLifeConnectionMethods.HOTSPOT
            }.initiation,
        )
        assertEquals(
            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
            capabilities.single {
                it.methodKey == CarLifeConnectionMethods.WIFI_DIRECT
            }.setupAction,
        )
        assertNull(
            capabilities.single {
                it.methodKey == CarLifeConnectionMethods.HOTSPOT
            }.setupAction,
        )
        assertEquals(
            "Keep your Android phone unlocked with Bluetooth and Wi-Fi enabled. " +
                "Allow the CarLife connection when prompted on first use.",
            capabilities.single {
                it.methodKey == CarLifeConnectionMethods.WIFI_DIRECT
            }.connectionHelp,
        )
    }

    @Test
    fun carLifeMethodSelectionKeepsMethodAndNetworkPlanConsistent() {
        val hotspot = requireNotNull(
            HostProtocolCatalog.registrations.selectMethod(
                method = CarLifeConnectionMethods.HOTSPOT,
                current = HostConnectionPreferences(
                    projection = testProjectionSettings(),
                    network = ProjectionNetworkSettings(),
                ),
                availableHotspotModes = HostNetworkPolicy(apiLevel = 33).availableModes,
            ),
        )
        assertEquals(
            ConnectionMethodId("hotspot"),
            hotspot.projection.methodFor(ProtocolId("carlife")),
        )
        assertEquals(
            WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            hotspot.network.wirelessHotspotMode,
        )

        val wifiDirect = requireNotNull(
            HostProtocolCatalog.registrations.selectMethod(
                method = CarLifeConnectionMethods.WIFI_DIRECT,
                current = HostConnectionPreferences(
                    projection = hotspot.projection,
                    network = hotspot.network,
                ),
                availableHotspotModes = HostNetworkPolicy(apiLevel = 33).availableModes,
            ),
        )
        assertEquals(
            ConnectionMethodId("wifi-direct"),
            wifiDirect.projection.methodFor(ProtocolId("carlife")),
        )
        assertEquals(WirelessHotspotMode.WIFI_P2P, wifiDirect.network.wirelessHotspotMode)
    }

    @Test
    fun carLifeHotspotIgnoresLocalOnlyHotspot() {
        val hotspot = requireNotNull(
            HostProtocolCatalog.registrations.selectMethod(
                method = CarLifeConnectionMethods.HOTSPOT,
                current = HostConnectionPreferences(
                    projection = testProjectionSettings(),
                    network = ProjectionNetworkSettings(),
                ),
                availableHotspotModes = listOf(
                    WirelessHotspotMode.WIFI_P2P,
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                    WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
                ),
            ),
        )
        assertEquals(WirelessHotspotMode.HEAD_UNIT_HOTSPOT, hotspot.network.wirelessHotspotMode)
    }

    @Test
    fun passiveHotspotIsUnavailableWithoutAUsableBackend() {
        val invalidManual = ProjectionNetworkSettings(
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )

        val settings = testProductSettings().withNetwork(CarLifeConnectionMethods.HOTSPOT, invalidManual)
        fun available(policy: HostNetworkPolicy): Boolean = HostProtocolCatalog.registrations.capabilities(
            context = RuntimeEnvironment.getApplication(),
            settings = settings,
            wiredDisabledReason = "wired disabled",
            wirelessDisabledReason = "wireless disabled",
            networkPolicy = policy,
        ).single { it.methodKey == CarLifeConnectionMethods.HOTSPOT }.available

        assertEquals(false, available(HostNetworkPolicy(apiLevel = 22)))
        assertEquals(true, available(HostNetworkPolicy(
            com.geekplay.platform.android.network.HeadUnitNetworkMode.SYSTEM_HOTSPOT, apiLevel = 22,
        )))
    }

    @Test
    fun thirdProtocolWithMultipleMethodsNeedsNoCentralMapperBranch() {
        val protocol = ProtocolId("android-auto")
        val wireless = ConnectionMethodId("wifi-aware")
        val registration = object : HostProtocolRegistration {
            override fun usbMethod(device: HostUsbDeviceIdentity): ConnectionMethodId? =
                ConnectionMethodId("usb").takeIf { device.vendorId == 0x1234 }

            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by this catalog capability test")
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                    ConnectionMethodDescriptor(
                        wireless,
                        ConnectionMethodKind.WIRELESS,
                        ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            )
        }
        val wirelessKey = ConnectionMethodKey(protocol, wireless)
        val autoStart = object : HostWirelessAutoStartPolicy {
            override val protocolId = protocol
            override val method = wirelessKey
            override val bluetoothEndpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT
            override fun selectDevice(context: android.content.Context, bluetoothAddress: String) = Unit
            override fun selectedAddress(context: android.content.Context): String? = null
        }
        val catalog = HostProtocolRegistrationCatalog(
            listOf(
                HostProtocolIntegration(
                    host = registration,
                    runtime = FakeRuntimeFactory(protocol),
                    freshInstallMethod = wireless,
                    autoStart = autoStart,
                ),
            ),
        )
        val capabilities = catalog.capabilities(
            context = RuntimeEnvironment.getApplication(),
            settings = testProductSettings(
                projection = testProjectionSettings().withMethod(wirelessKey),
            ),
            wiredDisabledReason = "disabled",
            wirelessDisabledReason = "disabled",
        )

        assertEquals(2, capabilities.size)
        assertEquals(
            ConnectionInitiation.SELECT_DEVICE,
            capabilities.single { it.methodKey == wirelessKey }.initiation,
        )
        assertEquals(
            "Android Auto",
            capabilities.single { it.methodKey == wirelessKey }.protocolDisplayName,
        )
        assertEquals(
            "Wifi Aware",
            capabilities.single { it.methodKey == wirelessKey }.methodDisplayName,
        )
        assertEquals(
            emptySet<WirelessHotspotMode>(),
            capabilities.single { it.methodKey == wirelessKey }.networkModes,
        )
        assertEquals(
            ProjectionLaunchTarget(
                ConnectionMethodKey(protocol, ConnectionMethodId("usb")),
                ProjectionLaunchTrigger.USB_ATTACH,
            ),
            catalog.usbTarget(
                testProjectionSettings().withMethod(wirelessKey),
                HostUsbDeviceIdentity(
                    vendorId = 0x1234,
                    productId = 0x5678,
                    interfaces = emptyList(),
                ),
            ),
        )
        assertEquals(
            wirelessKey,
            catalog.wirelessAutoStartPolicy(wirelessKey)?.method,
        )
    }

    @Test
    fun duplicateProtocolRegistrationsAreRejected() {
        val registration = object : HostProtocolRegistration {
            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by duplicate registration validation")
            override val descriptor = ProtocolDescriptor(
                ProtocolId("third"),
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolRegistrationCatalog(
                listOf(
                    HostProtocolIntegration(
                        host = registration,
                        runtime = FakeRuntimeFactory(registration.protocolId),
                    ),
                    HostProtocolIntegration(
                        host = registration,
                        runtime = FakeRuntimeFactory(registration.protocolId),
                    ),
                ),
            )
        }
    }

    @Test
    fun integrationRejectsUndeclaredAutoStartMethod() {
        val protocol = ProtocolId("third")
        val registration = object : HostProtocolRegistration {
            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by registration validation")
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )
        }
        val autoStart = object : HostWirelessAutoStartPolicy {
            override val protocolId = protocol
            override val method = ConnectionMethodKey(
                protocol,
                ConnectionMethodId("missing-wireless-method"),
            )
            override val bluetoothEndpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT
            override fun selectDevice(context: android.content.Context, bluetoothAddress: String) = Unit
            override fun selectedAddress(context: android.content.Context): String? = null
        }

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(protocol),
                autoStart = autoStart,
            )
        }
    }

    @Test
    fun discoveryProviderMustBelongToADeclaredMethod() {
        val protocol = ProtocolId("third")
        val registration = object : HostProtocolRegistration {
            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by registration validation")
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )

            override fun createDiscoveryProviders(
                context: android.content.Context,
                bluetoothFactory: com.geekplay.network.WirelessBluetoothAdapterFactory,
            ): List<ConnectionDiscoveryProvider> =
                listOf(
                    object : ConnectionDiscoveryProvider {
                        override val method = ConnectionMethodKey(
                            protocol,
                            ConnectionMethodId("missing-wireless-method"),
                        )

                        override fun cachedTargets(): List<ConnectionDiscoveryTarget> = emptyList()
                        override fun selectedTarget(): ConnectionTargetId? = null
                        override fun discover(
                            isCancelled: () -> Boolean,
                        ): com.geekplay.application.ConnectionDiscoveryOutcome =
                            com.geekplay.application.ConnectionDiscoveryOutcome.Completed(
                                emptyList(),
                            )
                        override fun persistSelection(target: ConnectionTargetId?) = Unit
                    },
                )
        }
        val catalog = HostProtocolRegistrationCatalog(
            listOf(
                HostProtocolIntegration(
                    host = registration,
                    runtime = FakeRuntimeFactory(protocol),
                ),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            catalog.createDiscoveryProviders(
                RuntimeEnvironment.getApplication(),
                com.geekplay.network.AndroidWirelessBluetoothAdapterFactory,
            )
        }
    }

    @Test
    fun settingsContributionMustBelongToItsRegisteredProtocol() {
        val registration = object : HostProtocolRegistration {
            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by registration validation")
            override val descriptor = ProtocolDescriptor(
                ProtocolId("registered-protocol"),
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )
        }
        val contribution = object : HostProtocolSettingsContribution {
            override val protocolId = ProtocolId("different-protocol")

            override fun build(
                section: HostProtocolSettingsSection,
                environment: HostProtocolSettingsEnvironment,
            ) = HostProtocolSettingsScreenModel.EMPTY
        }

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(registration.protocolId),
                settingsUi = contribution,
            )
        }
    }

    @Test
    fun integrationRejectsMismatchedRuntimeOwner() {
        val registration = object : HostProtocolRegistration {
            override val descriptor = ProtocolDescriptor(
                ProtocolId("host"),
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )

            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by validation")
        }

        assertThrows(IllegalArgumentException::class.java) {
            HostProtocolIntegration(
                host = registration,
                runtime = FakeRuntimeFactory(ProtocolId("runtime")),
            )
        }
    }

    @Test
    fun runtimeCatalogRejectsRegistrationFromAnotherProtocol() {
        val protocol = ProtocolId("host")
        val registration = object : HostProtocolRegistration {
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("usb"),
                        ConnectionMethodKind.USB,
                        ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            )

            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by runtime validation")
        }
        val mismatchedRuntime = object : HostProtocolRuntimeFactory {
            override val protocolId = protocol

            override fun createRegistration(
                environment: HostProtocolRuntimeEnvironment,
            ): ProjectionRuntimeRegistration =
                FakeRuntimeFactory(ProtocolId("other"))
                    .createRegistration(environment)
        }
        val catalog = HostProtocolRegistrationCatalog(
            listOf(
                HostProtocolIntegration(
                    host = registration,
                    runtime = mismatchedRuntime,
                ),
            ),
        )

        assertThrows(IllegalArgumentException::class.java) {
            catalog.runtimeCatalog(testRuntimeEnvironment())
        }
    }

    private class FakeRuntimeRequest(
        protocolId: ProtocolId,
    ) : ProjectionStartRequest {
        override val connectionMethod =
            ConnectionMethodKey(protocolId, ConnectionMethodId("test"))
    }

    private data class FakeSettings(
        val value: Int,
    ) : ProtocolSettingsValue

    private class FakeSettingsRegistration(
        override val protocolId: ProtocolId,
        private val defaultValue: Int,
    ) : ProtocolSettingsRegistration<FakeSettings> {
        override val key = ProtocolSettingsKey(protocolId, FakeSettings::class.java)
        override val schema = com.geekplay.configuration.SettingsSchema.ObjectValue(emptyMap())

        override fun freshInstallDefaults(
            profile: HeadUnitProfile,
            productIdentity: ProductIdentity,
        ): FakeSettings = FakeSettings(defaultValue)

        override fun decode(
            values: Map<String, *>,
            defaults: FakeSettings,
        ): ProtocolSettingsDecodeResult<FakeSettings> =
            ProtocolSettingsDecodeResult.Current(defaults)

        override fun encode(value: FakeSettings): Map<String, Any> =
            mapOf("value" to value.value)
    }

    private class FakeRuntimeSession(
        protocolId: ProtocolId,
    ) : ProjectionSession {
        override val connectionMethod =
            ConnectionMethodKey(protocolId, ConnectionMethodId("test"))
        override val identity = ProjectionSessionIdentity()
        override val inputSink = VehicleInputSink { false }

        override fun start(observer: ProjectionSessionLifecycleObserver) = Unit

        override fun closeAndAwait(
            warningTimeoutMillis: Long,
        ): ProjectionSessionCloseResult = ProjectionSessionCloseResult(
            completed = true,
            exceededWarningTimeout = false,
        )
    }

    private class FakeRuntimeFactory(
        override val protocolId: ProtocolId,
    ) : HostProtocolRuntimeFactory {
        private val key = ProjectionRuntimeKey(
            protocolId = protocolId,
            requestClass = FakeRuntimeRequest::class.java,
            sessionClass = FakeRuntimeSession::class.java,
        )

        override fun createRegistration(
            environment: HostProtocolRuntimeEnvironment,
        ): ProjectionRuntimeRegistration =
            com.geekplay.projection.runtime.TypedProjectionRuntimeRegistration(key) {
                FakeRuntimeSession(protocolId)
            }
    }

    private fun singleMethodIntegration(
        protocol: ProtocolId,
        freshInstallDefault: Boolean = false,
    ): HostProtocolIntegration {
        val registration = object : HostProtocolRegistration {
            override val descriptor = ProtocolDescriptor(
                protocol,
                listOf(
                    ConnectionMethodDescriptor(
                        ConnectionMethodId("wireless"),
                        ConnectionMethodKind.WIRELESS,
                        ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            )

            override fun createCoordinator(
                activity: ProjectionHostActivity,
            ): HostProtocolCoordinator = error("Not used by fresh-install validation")
        }
        return HostProtocolIntegration(
            host = registration,
            runtime = FakeRuntimeFactory(protocol),
            freshInstallDefault = freshInstallDefault,
        )
    }

    private fun testRuntimeEnvironment(): HostProtocolRuntimeEnvironment {
        val context: android.app.Application = RuntimeEnvironment.getApplication()
        val plan = com.geekplay.platform.host.compileHeadUnitPlatformPlan(
            com.geekplay.vehicle.ResolvedHeadUnitProfile(
                com.geekplay.vehicle.HeadUnitProfiles.STANDARD_ANDROID,
            ),
        )
        val platform =
            com.geekplay.platform.host.standardHeadUnitPlatformComposition(plan)
        return HostProtocolRuntimeEnvironment(
            context = context,
            platform = platform,
            retainedNetworkOwner =
                com.geekplay.platform.android.network.RetainedHeadUnitNetworkOwner(
                    platform.projection.networkFactory.create(context),
                ),
        )
    }
}
