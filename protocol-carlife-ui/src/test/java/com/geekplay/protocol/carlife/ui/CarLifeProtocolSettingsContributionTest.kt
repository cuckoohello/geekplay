package com.geekplay.protocol.carlife.ui

import android.content.Context
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsItemModel
import com.geekplay.ui.host.HostProtocolSettingsOptions
import com.geekplay.ui.host.HostProtocolSettingsSection
import com.geekplay.ui.host.HostSettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeProtocolSettingsContributionTest {
    @Test
    fun audioOutputSegmentEditsOnlyTheCarLifeDraft() {
        var state = state()
        val contribution = CarLifeProtocolSettingsContribution()
        val environment = HostProtocolSettingsEnvironment(
            context = context,
            stateProvider = { state },
            onProtocolSettingsChanged = { change ->
                state = state.copy(
                    protocolSettings = state.protocolSettings.applying(change),
                )
            },
            onCommand = {},
            options = HostProtocolSettingsOptions(),
        )

        val mode = contribution.build(
            HostProtocolSettingsSection.AUDIO_OUTPUT,
            environment,
        ).groups.single().items
            .filterIsInstance<HostProtocolSettingsItemModel.Segmented>()
            .single()

        assertEquals(
            context.getString(R.string.carlife_settings_audio_output_projection),
            mode.options[0].label,
        )
        assertEquals(
            context.getString(R.string.carlife_settings_audio_output_bluetooth),
            mode.options[1].label,
        )
        assertEquals(0, mode.selectedIndex)

        mode.onSelected(1)

        assertTrue(
            state.protocolSettings.require(CarLifeSettings.KEY)
                .carBluetoothAudioEnabled,
        )
    }

    @Test
    fun displaySectionOffersFiveResolutionTiersAndEditsOnlyTheCarLifeDraft() {
        var state = state()
        val contribution = CarLifeProtocolSettingsContribution()
        val environment = HostProtocolSettingsEnvironment(
            context = context,
            stateProvider = { state },
            onProtocolSettingsChanged = { change ->
                state = state.copy(
                    protocolSettings = state.protocolSettings.applying(change),
                )
            },
            onCommand = {},
            options = HostProtocolSettingsOptions(),
        )

        val dropdown = contribution.build(
            HostProtocolSettingsSection.DISPLAY,
            environment,
        ).groups.single().items
            .filterIsInstance<HostProtocolSettingsItemModel.Dropdown>()
            .single {
                it.label == context.getString(
                    com.geekplay.ui.host.R.string.host_settings_video_resolution,
                )
            }

        assertEquals(5, dropdown.options.size)
        assertEquals(0, dropdown.selectedIndex)
        assertEquals(
            context.getString(com.geekplay.ui.host.R.string.host_settings_video_resolution),
            dropdown.label,
        )
        assertTrue(dropdown.description?.isNotBlank() == true)

        dropdown.onSelected(2)

        assertEquals(
            6,
            state.protocolSettings.require(CarLifeSettings.KEY).videoScaleTenths,
        )
    }

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    private fun state(): HostSettingsUiState {
        val draft = ProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = ProtocolId("carlife"),
                selectedMethodByProtocol =
                    mapOf(ProtocolId("carlife") to ConnectionMethodId("usb")),
            ),
            host = HostSettings(),
        )
        return HostSettingsUiState(
            productIdentity = ProductIdentity("Test Product", "test-product"),
            draft = draft,
            protocolSettings =
                ProtocolSettingsSnapshot.EMPTY.with(
                    CarLifeSettings.KEY,
                    CarLifeSettings(),
                ),
            availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
            hotspotSummary = "",
            manualHotspotError = null,
            appVersionName = "",
            canExitApplication = false,
        )
    }
}
