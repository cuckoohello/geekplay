package com.geekplay.ui.host

import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSettingsDraftControllerTest {
    private var state = HostSettingsUiState(
        productIdentity =
            com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
        draft = testProductSettings(),
        availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
        hotspotSummary = "",
        manualHotspotError = null,
        appVersionName = "",
        canExitApplication = false,
    )
    private val commands = mutableListOf<HostUiCommand>()
    private val controller = HostSettingsDraftController(
        state = { state },
        publish = { state = it },
        commands = HostCommandCallbacks(
            settings = commands::add,
            connection = commands::add,
            protocol = commands::add,
            vehicle = commands::add,
            maintenance = commands::add,
        ),
    )

    @Test
    fun hostAndMethodChangesUpdateOneLocalDraftBeforeDispatch() {
        controller.changeHost(
            state.draft.host.copy(appearance = HostAppearance.DARK),
        )
        val usb = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("usb"),
        )
        controller.changeConnectionKindEnabled(
            protocol = usb.protocol,
            kind = com.geekplay.projection.ConnectionMethodKind.USB,
            methods = listOf(usb),
            enabled = false,
        )

        assertEquals(HostAppearance.DARK, state.draft.host.appearance)
        assertFalse(state.draft.projection.isMethodEnabled(usb))
        assertEquals(
            listOf(
                HostSettingsCommand.ChangeHost(state.draft.host),
                HostSettingsCommand.SetConnectionKindEnabled(
                    usb.protocol,
                    com.geekplay.projection.ConnectionMethodKind.USB,
                    false,
                ),
            ),
            commands.filterNot { it == HostSettingsCommand.Persist },
        )
    }

    @Test
    fun protocolEnablementUpdatesTheLocalDraftBeforeDispatch() {
        val protocol = ProtocolId("carlife")

        controller.changeProtocolEnabled(protocol, enabled = false)

        assertFalse(state.draft.projection.isProtocolEnabled(protocol))
        assertEquals(
            HostSettingsCommand.SetProtocolEnabled(protocol, false),
            commands.first(),
        )
    }

    @Test
    fun connectionPreferenceChangeReportsOnlyStructuralModeChanges() {
        val method = state.draft.projection.methodKeyFor(
            state.draft.projection.selectedProtocol,
        )
        val sameMode = ProjectionNetworkSettings(
            wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
            manualHotspotSsid = "ignored",
        )

        assertFalse(controller.changeConnectionPreferences(method, sameMode))
        assertEquals(sameMode.copy(manualHotspotSsid = ""), state.draft.networkFor(method))

        val manual = sameMode.copy(
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
        )
        assertTrue(controller.changeConnectionPreferences(method, manual))
        assertEquals(manual, state.draft.networkFor(method))
        assertEquals(
            HostSettingsCommand.ChangeConnectionPreferences(method, manual),
            commands.last { it != HostSettingsCommand.Persist },
        )
    }

    @Test
    fun editingAnInactiveProtocolsWirelessModeDoesNotChangeTheHomeSelection() {
        val homeProtocol = state.draft.projection.selectedProtocol
        val carLifeHotspot = ConnectionMethodKey(
            ProtocolId("carlife"),
            ConnectionMethodId("hotspot"),
        )
        val manual = ProjectionNetworkSettings(
            wirelessHotspotMode = WirelessHotspotMode.HEAD_UNIT_HOTSPOT,
            manualHotspotSsid = "Head unit",
        )

        controller.changeConnectionPreferences(carLifeHotspot, manual)

        assertEquals(homeProtocol, state.draft.projection.selectedProtocol)
        assertEquals(
            carLifeHotspot.method,
            state.draft.projection.methodFor(carLifeHotspot.protocol),
        )
        assertEquals(manual, state.draft.networkFor(carLifeHotspot))
    }

    @Test
    fun immediateSaveExperiencePersistsAfterEveryAcceptedEdit() {
        val immediateCommands = mutableListOf<HostUiCommand>()
        val immediate = HostSettingsDraftController(
            state = { state },
            publish = { state = it },
            commands = HostCommandCallbacks(
                settings = immediateCommands::add,
                connection = immediateCommands::add,
                protocol = immediateCommands::add,
                vehicle = immediateCommands::add,
                maintenance = immediateCommands::add,
            ),
        )
        val performance = state.draft.performance.copy(mainMediaAudioBufferDurationMs = 500)

        immediate.changePerformance(performance)

        assertEquals(performance, state.draft.performance)
        assertEquals(
            listOf(
                HostSettingsCommand.ChangePerformance(performance),
                HostSettingsCommand.Persist,
            ),
            immediateCommands,
        )
    }
}
