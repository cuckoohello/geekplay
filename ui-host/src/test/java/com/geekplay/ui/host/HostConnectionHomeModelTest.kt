package com.geekplay.ui.host

import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.RequiredUserAction
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.projection.ConnectionStartDecision
import com.geekplay.projection.ConnectionStartRejection
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostConnectionHomeModelTest {
    @Test
    fun aDisabledFailedMethodCannotOfferAnEnabledRetry() {
        val base = state(retryAvailable = true, requiresAttention = true)
        val unavailable = base.copy(
            projection = base.projection.withMethodEnabled(wirelessMethod(ProtocolId("carplay")), false),
            connection = base.connection.copy(capabilities = base.connection.capabilities.map {
                if (it.kind == ConnectionMethodKind.WIRELESS) it.copy(available = false) else it
            }),
        )
        val model = requireNotNull(resolve(unavailable))
        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertFalse(model.primaryEnabled)
    }

    @Test
    fun aFailedMethodDoesNotOverrideTheAllProtocolsDisabledHome() {
        val base = state(retryAvailable = true, requiresAttention = true)
        val off = base.copy(
            projection = base.projection.withProtocolEnabled(ProtocolId("carplay"), false)
                .withProtocolEnabled(ProtocolId("carlife"), false),
            connection = base.connection.copy(failedMethod = wirelessMethod(ProtocolId("carplay"))),
        )
        assertNull(resolve(off))
    }

    private val usbDisabledDescription = "USB disabled"

    @Test
    fun controllerRepairProblemOffersItsOwnPrimaryActionAndHelp() {
        val model = requireNotNull(resolve(
            state(
                requiresAttention = true,
                retryAvailable = true,
                problem = ProjectionProblem(
                    protocolId = ProtocolId("carplay"),
                    category = ProjectionProblemCategory.PLATFORM,
                    diagnosticCode = "protocol.iap2-ready",
                    requiredAction = RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
                    retryable = true,
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.REPAIR_CONTROLLER, model.primaryAction)
        assertEquals(R.string.host_ui_repair_controller, model.primaryLabelResource)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_action_repair_controller),
            model.help,
        )
        assertTrue(model.primaryEnabled)
    }

    @Test
    fun aRunningControllerRepairHidesTheRepairButton() {
        val model = requireNotNull(resolve(
            state(
                requiresAttention = true,
                problem = ProjectionProblem(
                    protocolId = ProtocolId("carplay"),
                    category = ProjectionProblemCategory.PLATFORM,
                    diagnosticCode = "protocol.iap2-ready",
                    requiredAction = RequiredUserAction.REPAIR_PROJECTION_CONTROLLER,
                    retryable = true,
                ),
                connection = HostConnectionUiState(
                    capabilities = defaultCapabilities(),
                    repair = HostRepairProgressUiState(
                        stageCode = "waiting-phone",
                        stageLabel = "Waiting for phone",
                        stepIndex = 0,
                        state = HostRepairStageState.RUNNING,
                    ),
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.WAIT, model.primaryAction)
        assertFalse(model.primaryEnabled)
    }

    @Test
    fun typedProblemMakesNextActionPrimaryWithoutParsingStageText() {
        val model = requireNotNull(resolve(
            state(
                requiresAttention = true,
                problem = ProjectionProblem(
                    protocolId = ProtocolId("carplay"),
                    category = ProjectionProblemCategory.PERMISSION,
                    diagnosticCode = "usb.permission-denied",
                    requiredAction = RequiredUserAction.GRANT_PERMISSION,
                    retryable = true,
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.RETRY, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_action_grant_permission),
            model.help,
        )
        assertTrue(model.needsAttention)
    }

    @Test
    fun wirelessCarPlayRequiresASelectedDevice() {
        val model = requireNotNull(resolve(
            state(
                connection = HostConnectionUiState(
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(
                            HostWirelessProjectionCandidate(
                                id = "iphone",
                                name = "iPhone",
                                detail = "Paired",
                                methodKey = wirelessMethod(ProtocolId("carplay")),
                            ),
                        ),
                        selectedCandidateIds = mapOf(
                            wirelessMethod(ProtocolId("carplay")) to "iphone",
                        ),
                    ),
                ),
            ),
        ))

        assertEquals(
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            model.primaryAction,
        )
        assertEquals(ProtocolId("carplay"), model.protocol)
        assertTrue(model.primaryEnabled)
        assertEquals("iphone", model.selectedCandidateId)
        assertTrue(model.selectionEnabled)
        assertTrue(model.usbEnabled)
        assertFalse(model.showDisconnect)
        assertEquals(
            HostConnectionText.Text("Follow the phone prompts for Carplay."),
            model.help,
        )
    }

    @Test
    fun activeWirelessModeWithoutASelectedDeviceOffersRefresh() {
        val model = requireNotNull(resolve(state()))

        assertEquals(
            HostConnectionPrimaryAction.REFRESH_DEVICES,
            model.primaryAction,
        )
        assertTrue(model.primaryEnabled)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_no_wireless_devices),
            model.stage,
        )
        assertFalse(model.candidateSelectionVisible)
    }

    @Test
    fun failedDeviceRefreshExplainsTheFailureAndKeepsRetryAvailable() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = defaultCapabilities(),
                        discovery = HostConnectionDiscoveryUiState(
                            failedMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.REFRESH_DEVICES, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_wireless_device_refresh_failed),
            model.stage,
        )
        assertEquals(
            HostConnectionText.Resource(
                R.string.host_ui_wireless_device_refresh_failed_help,
            ),
            model.help,
        )
        assertTrue(model.primaryEnabled)
        assertTrue(model.needsAttention)
    }

    @Test
    fun disabledBluetoothOffersTheTypedSettingsAction() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = defaultCapabilities().map { capability ->
                            if (capability.methodKey == method) {
                                capability.copy(
                                    setupAction =
                                        HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS,
                                )
                            } else {
                                capability
                            }
                        },
                        discovery = HostConnectionDiscoveryUiState(
                            failedMethods = setOf(method),
                            setupRequiredMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.OPEN_SETUP, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_action_enable_bluetooth),
            model.help,
        )
        assertEquals(HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS, model.setupAction)
        assertTrue(model.primaryEnabled)
        assertTrue(model.needsAttention)
    }

    @Test
    fun unavailableBluetoothDisablesTheWirelessAction() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = defaultCapabilities(),
                        discovery = HostConnectionDiscoveryUiState(
                            unavailableMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_wireless_device_unavailable),
            model.stage,
        )
        assertFalse(model.primaryEnabled)
        assertFalse(model.needsAttention)
    }

    @Test
    fun failedRefreshWithRetainedCandidateKeepsConnectionAvailable() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val candidate = HostWirelessProjectionCandidate(
            id = "iphone",
            name = "iPhone",
            detail = "Paired",
            methodKey = method,
        )
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = defaultCapabilities(),
                        discovery = HostConnectionDiscoveryUiState(
                            candidates = listOf(candidate),
                            selectedCandidateIds = mapOf(method to candidate.id),
                            failedMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            model.primaryAction,
        )
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_wireless_device_refresh_failed),
            model.stage,
        )
        assertEquals(candidate.id, model.selectedCandidateId)
        assertTrue(model.candidateSelectionVisible)
        assertFalse(model.candidateSelectionEnabled)
        assertTrue(model.primaryEnabled)
        assertTrue(model.needsAttention)
    }

    @Test
    fun staleDiscoveryFailureDoesNotOverrideAnActiveSession() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        phase = HostConnectionPhase.CONNECTED,
                        activeMethod = method,
                        capabilities = defaultCapabilities(),
                        disconnectEnabled = true,
                        returnToProjectionEnabled = true,
                        discovery = HostConnectionDiscoveryUiState(
                            failedMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION,
            model.primaryAction,
        )
        assertFalse(model.needsAttention)
    }

    @Test
    fun staleDiscoveryFailureDoesNotOverrideAnUnavailableMethod() {
        val method = wirelessMethod(ProtocolId("carplay"))
        val unavailableReason = "Wireless projection is disabled"
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = listOf(
                            testHostConnectionCapability(
                                protocol = method.protocol,
                                kind = ConnectionMethodKind.WIRELESS,
                                available = false,
                                unavailableReason = unavailableReason,
                                methodKey = method,
                                initiation = ConnectionInitiation.SELECT_DEVICE,
                            ),
                        ),
                        discovery = HostConnectionDiscoveryUiState(
                            failedMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertEquals(HostConnectionText.Text(unavailableReason), model.stage)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_connection_help),
            model.help,
        )
        assertFalse(model.primaryEnabled)
        assertFalse(model.needsAttention)
    }

    @Test
    fun carLifeWifiDirectAutomaticallySelectsItsOnlyDevice() {
        val candidate = HostWirelessProjectionCandidate(
            id = "bt:AA:BB:CC:DD:EE:FF",
            name = "CarLife phone",
            detail = "Paired",
            methodKey = wirelessMethod(ProtocolId("carlife")),
        )
        val capabilities = listOf(
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.WIRELESS,
                available = true,
                initiation = ConnectionInitiation.SELECT_DEVICE,
            ),
        )
        val withoutSelection = requireNotNull(resolve(
            state(
                protocol = ProtocolId("carlife"),
                connection = HostConnectionUiState(
                    capabilities = capabilities,
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(candidate),
                    ),
                ),
            ),
        ))
        val withSelection = requireNotNull(resolve(
            state(
                protocol = ProtocolId("carlife"),
                connection = HostConnectionUiState(
                    capabilities = capabilities,
                    discovery = HostConnectionDiscoveryUiState(
                        candidates = listOf(candidate),
                        selectedCandidateIds = mapOf(
                            wirelessMethod(ProtocolId("carlife")) to candidate.id,
                        ),
                    ),
                ),
            ),
        ))

        assertEquals(
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            withoutSelection.primaryAction,
        )
        assertTrue(withoutSelection.primaryEnabled)
        assertEquals(candidate.id, withoutSelection.selectedCandidateId)
        assertTrue(withoutSelection.candidateSelectionVisible)
        assertFalse(withoutSelection.candidateSelectionEnabled)
        assertTrue(withSelection.primaryEnabled)
        assertEquals(candidate.id, withSelection.selectedCandidateId)
        assertTrue(withSelection.candidateSelectionVisible)
        assertFalse(withSelection.candidateSelectionEnabled)
        assertEquals(
            R.string.host_ui_selected_device_ready,
            (withSelection.stage as HostConnectionText.Resource).id,
        )
    }

    @Test
    fun passiveCarLifeHotspotCanStartWithoutASelectedDevice() {
        val model = requireNotNull(resolve(
            state(
                protocol = ProtocolId("carlife"),
                connection = HostConnectionUiState(
                    capabilities = listOf(
                        testHostConnectionCapability(
                            ProtocolId("carlife"),
                            ConnectionMethodKind.WIRELESS,
                            available = true,
                            initiation = ConnectionInitiation.WAIT_FOR_PHONE,
                        ),
                    ),
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.START_HOTSPOT_WAIT, model.primaryAction)
        assertTrue(model.primaryEnabled)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_hotspot_ready_to_start),
            model.stage,
        )
    }

    @Test
    fun futureProtocolAppearsFromCapabilitiesWithoutChangingUiEnums() {
        val future = ProtocolId("android-auto")
        val capabilities = listOf(
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.WIRELESS,
                available = true,
            ),
            testHostConnectionCapability(
                future,
                ConnectionMethodKind.WIRELESS,
                available = true,
            ),
        )

        val model = requireNotNull(resolve(
            state(
                protocol = future,
                connection = HostConnectionUiState(capabilities = capabilities),
            ),
        ))

        assertEquals(
            listOf(ProtocolId("carplay"), future),
            model.protocolChoices.map(HostProtocolChoice::protocol),
        )
        assertEquals(future, model.protocol)
        assertEquals("Android Auto · Wireless", model.identityLabel)
    }

    @Test
    fun unavailablePersistedProtocolIsRejectedWithoutChangingUserIntent() {
        val unavailable = ProtocolId("hicar")
        val state = state(protocol = unavailable)

        assertNull(resolve(state))
        assertEquals(unavailable, state.projection.selectedProtocol)
    }

    @Test
    fun candidateFromAnotherMethodOfTheSameProtocolCannotAuthorizeStart() {
        val direct = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("wifi-direct"),
        )
        val hotspotBootstrap = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("vendor-bootstrap"),
        )
        val capability = testHostConnectionCapability(
            protocol = ProtocolId("carlife"),
            kind = ConnectionMethodKind.WIRELESS,
            available = true,
            methodKey = direct,
            initiation = ConnectionInitiation.SELECT_DEVICE,
        )
        val state = HostConnectionUiState(
            capabilities = listOf(capability),
            discovery = HostConnectionDiscoveryUiState(
                candidates = listOf(
                    HostWirelessProjectionCandidate(
                        id = "same-phone",
                        name = "Phone",
                        detail = "Offered by another method",
                        methodKey = hotspotBootstrap,
                    ),
                ),
                selectedCandidateIds = mapOf(
                    hotspotBootstrap to "same-phone",
                ),
            ),
        )

        assertEquals(
            ConnectionStartDecision.Rejected(ConnectionStartRejection.DEVICE_NOT_OFFERED),
            state.evaluateStart(capability, "same-phone"),
        )
    }

    @Test
    fun exactConfiguredMethodSelectsAmongMultipleWirelessOffers() {
        val direct = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("wifi-direct"),
        )
        val hotspot = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("hotspot"),
        )
        val capabilities = listOf(
            testHostConnectionCapability(
                protocol = ProtocolId("carlife"),
                kind = ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = direct,
                initiation = ConnectionInitiation.SELECT_DEVICE,
            ),
            testHostConnectionCapability(
                protocol = ProtocolId("carlife"),
                kind = ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = hotspot,
                initiation = ConnectionInitiation.WAIT_FOR_PHONE,
            ),
        )
        val base = state(
            protocol = ProtocolId("carlife"),
            connection = HostConnectionUiState(capabilities = capabilities),
        )

        val hotspotModel = requireNotNull(resolve(
            base.copy(
                projection = base.projection.withMethod(hotspot),
            ),
        ))
        val directModel = requireNotNull(resolve(
            base.copy(
                projection = base.projection.withMethod(direct),
            ),
        ))

        assertEquals(hotspot, hotspotModel.methodKey)
        assertEquals(HostConnectionPrimaryAction.START_HOTSPOT_WAIT, hotspotModel.primaryAction)
        assertEquals(direct, directModel.methodKey)
        assertEquals(
            HostConnectionPrimaryAction.REFRESH_DEVICES,
            directModel.primaryAction,
        )
    }

    @Test
    fun exactActiveMethodOverridesConfiguredMethodWithoutKindGuessing() {
        val protocol = ProtocolId("carlife")
        val direct = ConnectionMethodKey(protocol, ConnectionMethodId("wifi-direct"))
        val hotspot = ConnectionMethodKey(protocol, ConnectionMethodId("hotspot"))
        val capabilities = listOf(
            testHostConnectionCapability(
                protocol = protocol,
                kind = ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = direct,
                initiation = ConnectionInitiation.SELECT_DEVICE,
            ),
            testHostConnectionCapability(
                protocol = protocol,
                kind = ConnectionMethodKind.WIRELESS,
                available = true,
                methodKey = hotspot,
                initiation = ConnectionInitiation.WAIT_FOR_PHONE,
            ),
        )
        val base = state(
            protocol = protocol,
            connection = HostConnectionUiState(
                activeMethod = hotspot,
                capabilities = capabilities,
                connectEnabled = false,
                disconnectEnabled = true,
            ),
        )

        val model = requireNotNull(resolve(
            base.copy(projection = base.projection.withMethod(direct)),
        ))

        assertEquals(hotspot, model.methodKey)
        assertEquals(HostConnectionPrimaryAction.START_HOTSPOT_WAIT, model.primaryAction)
    }

    @Test
    fun connectingStateLocksOwnershipChangingChoices() {
        val model = requireNotNull(resolve(
            state(
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTING,
                    connectEnabled = false,
                    disconnectEnabled = true,
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.WAIT, model.primaryAction)
        assertFalse(model.primaryEnabled)
        assertFalse(model.selectionEnabled)
        assertTrue(model.showDisconnect)
    }

    @Test
    fun failedAttemptWithoutAnActiveSessionStillOffersDisconnect() {
        val model = requireNotNull(resolve(
            state(
                retryAvailable = true,
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    connectEnabled = true,
                    disconnectEnabled = false,
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.RETRY, model.primaryAction)
        assertTrue(model.showDisconnect)
    }

    @Test
    fun usbSummaryReflectsOnlyTheSelectedProtocolPolicy() {
        val capabilities = listOf(
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.USB,
                available = false,
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.USB,
                available = false,
            ),
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.WIRELESS,
                available = true,
            ),
        )
        val model = requireNotNull(resolve(
            state(connection = HostConnectionUiState(capabilities = capabilities)),
        ))

        assertFalse(model.usbEnabled)
        assertEquals(
            "USB disabled",
            resolve(
                state(connection = HostConnectionUiState(capabilities = capabilities)),
                usbDisabledDescription = "USB disabled",
            )?.usbDescription,
        )
    }

    @Test
    fun anotherProtocolsUsbMethodDoesNotLeakIntoTheSelectedProtocolSummary() {
        val future = ProtocolId("android-auto")
        val capabilities = listOf(
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.USB,
                available = false,
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.USB,
                available = false,
            ),
            testHostConnectionCapability(
                future,
                ConnectionMethodKind.USB,
                available = true,
                methodKey = ConnectionMethodKey(future, ConnectionMethodId("usb")),
            ),
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.WIRELESS,
                available = true,
            ),
        )

        val model = requireNotNull(resolve(
            state(connection = HostConnectionUiState(capabilities = capabilities)),
        ))

        assertFalse(model.usbEnabled)
        assertEquals(
            usbDisabledDescription,
            model.usbDescription,
        )
    }

    @Test
    fun failurePromotesRetryAboveConnectionChoices() {
        val model = requireNotNull(resolve(
            state(
                retryAvailable = true,
                requiresAttention = true,
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.FAILED,
                    connectEnabled = false,
                ),
            ),
        ))

        assertEquals(HostConnectionPrimaryAction.RETRY, model.primaryAction)
        assertTrue(model.primaryEnabled)
        assertTrue(model.needsAttention)
    }

    @Test
    fun backgroundSessionPromotesReturnToProjection() {
        val model = requireNotNull(resolve(
            state(
                connection = HostConnectionUiState(
                    phase = HostConnectionPhase.CONNECTED,
                    activeMethod = ConnectionMethodKey(
                        ProtocolId("carlife"),
                        ConnectionMethodId("usb"),
                    ),
                    connectEnabled = false,
                    disconnectEnabled = true,
                    returnToProjectionEnabled = true,
                ),
            ),
        ))

        assertEquals(
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION,
            model.primaryAction,
        )
        assertEquals(ProtocolId("carlife"), model.protocol)
        assertEquals(
            ConnectionMethodKey(ProtocolId("carlife"), ConnectionMethodId("usb")),
            model.methodKey,
        )
        assertTrue(model.showDisconnect)
    }

    @Test
    fun protocolHomeStillPresentsWirelessAndUsbAsParallelPaths() {
        val future = ProtocolId("android-auto")
        val usb = ConnectionMethodKey(future, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(future, ConnectionMethodId("wireless"))
        val base = state(
            protocol = future,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                    ),
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = wireless,
                        initiation = ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            ),
        )

        val model = requireNotNull(
            resolve(
                base.copy(projection = base.projection.withMethod(usb)),
            ),
        )

        assertEquals(wireless, model.methodKey)
        assertEquals(HostConnectionPrimaryAction.REFRESH_DEVICES, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_no_wireless_devices),
            model.stage,
        )
        assertEquals(R.string.host_settings_refresh_devices, model.primaryLabelResource)
        assertTrue(model.primaryEnabled)
        assertFalse(model.candidateSelectionVisible)
    }

    @Test
    fun disabledUsbMethodExplainsChargeOnlyPolicyInsteadOfWaitingForACable() {
        val future = ProtocolId("hicar")
        val usb = ConnectionMethodKey(future, ConnectionMethodId("usb"))
        val base = state(
            protocol = future,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = future,
                        kind = ConnectionMethodKind.USB,
                        available = false,
                        unavailableReason = "Wired projection is disabled for charge-only use.",
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                    ),
                ),
            ),
        )

        val model = requireNotNull(
            resolve(
                base.copy(projection = base.projection.withMethod(usb)),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertEquals(
            HostConnectionText.Text(
                "Wired projection is disabled for charge-only use.",
            ),
            model.stage,
        )
        assertFalse(model.primaryEnabled)
        assertFalse(model.candidateSelectionVisible)
    }

    @Test
    fun wireOnlyProtocolKeepsUsbReadyAndWirelessUnavailable() {
        val protocol = ProtocolId("wire-only")
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        val base = state(
            protocol = protocol,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.USB,
                        available = true,
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                    ),
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = false,
                        unavailableReason = "Wireless projection is off.",
                        methodKey = wireless,
                        initiation = ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            ),
        )

        val model = requireNotNull(
            resolve(base.copy(projection = base.projection.withMethod(usb))),
        )

        assertTrue(model.usbEnabled)
        assertEquals(wireless, model.methodKey)
        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertEquals(
            HostConnectionText.Text("Wireless projection is off."),
            model.stage,
        )
        assertFalse(model.primaryEnabled)
    }

    @Test
    fun wirelessOnlyProtocolKeepsWirelessActionAndDisablesUsbPath() {
        val protocol = ProtocolId("wireless-only")
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        val base = state(
            protocol = protocol,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.USB,
                        available = false,
                        unavailableReason = "Wired projection is off.",
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                    ),
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = true,
                        methodKey = wireless,
                        initiation = ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            ),
        )

        val model = requireNotNull(
            resolve(base.copy(projection = base.projection.withMethod(wireless))),
        )

        assertFalse(model.usbEnabled)
        assertEquals(HostConnectionPrimaryAction.REFRESH_DEVICES, model.primaryAction)
        assertTrue(model.primaryEnabled)
    }

    @Test
    fun protocolWithEveryPathOffCannotStartEitherPath() {
        val protocol = ProtocolId("all-off")
        val usb = ConnectionMethodKey(protocol, ConnectionMethodId("usb"))
        val wireless = ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))
        val base = state(
            protocol = protocol,
            connection = HostConnectionUiState(
                capabilities = listOf(
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.USB,
                        available = false,
                        unavailableReason = "Wired projection is off.",
                        methodKey = usb,
                        initiation = ConnectionInitiation.USB_ATTACH,
                    ),
                    testHostConnectionCapability(
                        protocol = protocol,
                        kind = ConnectionMethodKind.WIRELESS,
                        available = false,
                        unavailableReason = "Wireless projection is off.",
                        methodKey = wireless,
                        initiation = ConnectionInitiation.SELECT_DEVICE,
                    ),
                ),
            ),
        )

        val model = requireNotNull(
            resolve(base.copy(projection = base.projection.withMethod(wireless))),
        )

        assertFalse(model.usbEnabled)
        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertFalse(model.primaryEnabled)
        assertFalse(model.protocolChoices.single().selectable)
    }

    @Test
    fun emptyDeviceOfferPromotesRefreshToThePrimaryAction() {
        val method = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("wireless"),
        )
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = listOf(
                            testHostConnectionCapability(
                                protocol = method.protocol,
                                kind = ConnectionMethodKind.WIRELESS,
                                available = true,
                                methodKey = method,
                                initiation = ConnectionInitiation.SELECT_DEVICE,
                            ),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.REFRESH_DEVICES, model.primaryAction)
        assertEquals(R.string.host_settings_refresh_devices, model.primaryLabelResource)
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_no_wireless_devices),
            model.stage,
        )
        assertEquals(
            HostConnectionText.Resource(R.string.host_ui_refresh_devices_help),
            model.help,
        )
        assertFalse(model.candidateSelectionVisible)
        assertTrue(model.primaryEnabled)
    }

    @Test
    fun refreshingEmptyDeviceOfferShowsOneDisabledProgressAction() {
        val method = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("wireless"),
        )
        val model = requireNotNull(
            resolve(
                state(
                    connection = HostConnectionUiState(
                        capabilities = listOf(
                            testHostConnectionCapability(
                                protocol = method.protocol,
                                kind = ConnectionMethodKind.WIRELESS,
                                available = true,
                                methodKey = method,
                                initiation = ConnectionInitiation.SELECT_DEVICE,
                            ),
                        ),
                        discovery = HostConnectionDiscoveryUiState(
                            refreshingMethods = setOf(method),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.WAIT, model.primaryAction)
        assertEquals(
            HostConnectionText.Resource(R.string.host_settings_refreshing_devices),
            model.stage,
        )
        assertFalse(model.primaryEnabled)
    }

    @Test
    fun unavailableMethodExplainsTheBlockInsteadOfOfferingRefresh() {
        val method = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("wireless"),
        )
        val model = requireNotNull(
            resolve(
                state(
                    protocol = method.protocol,
                    connection = HostConnectionUiState(
                        capabilities = listOf(
                            testHostConnectionCapability(
                                protocol = method.protocol,
                                kind = ConnectionMethodKind.WIRELESS,
                                available = false,
                                unavailableReason = "Wi-Fi Direct is unavailable",
                                methodKey = method,
                                initiation = ConnectionInitiation.SELECT_DEVICE,
                            ),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(HostConnectionPrimaryAction.UNAVAILABLE, model.primaryAction)
        assertEquals(
            HostConnectionText.Text("Wi-Fi Direct is unavailable"),
            model.stage,
        )
        assertFalse(model.primaryEnabled)
    }

    private fun resolve(
        state: HostUiState,
        usbDisabledDescription: String = this.usbDisabledDescription,
    ): HostConnectionHomeModel? =
        HostConnectionHomeResolver.resolve(state, usbDisabledDescription)

    private fun state(
        retryAvailable: Boolean = false,
        requiresAttention: Boolean = false,
        problem: ProjectionProblem? = null,
        connection: HostConnectionUiState = HostConnectionUiState(
            capabilities = listOf(
                testHostConnectionCapability(
                    ProtocolId("carplay"),
                    ConnectionMethodKind.USB,
                    available = true,
                ),
                testHostConnectionCapability(
                    ProtocolId("carplay"),
                    ConnectionMethodKind.WIRELESS,
                    available = true,
                ),
                testHostConnectionCapability(
                    ProtocolId("carlife"),
                    ConnectionMethodKind.USB,
                    available = true,
                ),
                testHostConnectionCapability(
                    ProtocolId("carlife"),
                    ConnectionMethodKind.WIRELESS,
                    available = false,
                ),
            ),
        ),
        protocol: ProtocolId = ProtocolId("carplay"),
    ): HostUiState =
        HostUiState(
            settingsOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(
                selectedProtocol = protocol,
                selectedMethodByProtocol = mapOf(
                    ProtocolId("carplay") to ConnectionMethodId("wireless"),
                    ProtocolId("carlife") to ConnectionMethodId("wireless"),
                    protocol to ConnectionMethodId("wireless"),
                ),
            ),
            connection = (if (connection.capabilities.isEmpty()) {
                    connection.copy(capabilities = defaultCapabilities())
                } else {
                    connection
                }).copy(
                    phase =
                        if (requiresAttention) {
                            HostConnectionPhase.FAILED
                        } else {
                            connection.phase
                        },
                    status = "Ready",
                    retryAvailable = retryAvailable,
                    problem = problem,
                ),
        )

    private fun wirelessMethod(protocol: ProtocolId) =
        ConnectionMethodKey(protocol, ConnectionMethodId("wireless"))

    private fun defaultCapabilities(): List<HostConnectionCapability> =
        listOf(
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.USB,
                available = true,
            ),
            testHostConnectionCapability(
                ProtocolId("carplay"),
                ConnectionMethodKind.WIRELESS,
                available = true,
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.USB,
                available = true,
            ),
            testHostConnectionCapability(
                ProtocolId("carlife"),
                ConnectionMethodKind.WIRELESS,
                available = false,
            ),
        )
}
