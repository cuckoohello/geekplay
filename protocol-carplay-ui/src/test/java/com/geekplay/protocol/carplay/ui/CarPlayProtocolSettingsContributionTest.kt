package com.geekplay.protocol.carplay.ui

import com.geekplay.ui.host.HostSettingsCommand
import android.content.Context
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.WirelessMicrophoneEncoding
import com.geekplay.ui.host.HostMicrophoneTestUiState
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsItemModel
import com.geekplay.ui.host.HostProtocolSettingsOptions
import com.geekplay.ui.host.HostProtocolSettingsSection
import com.geekplay.ui.host.HostSafeAreaEditorUiState
import com.geekplay.ui.host.HostUiCommand
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class CarPlayProtocolSettingsContributionTest {
    @Test
    fun microphoneEncodingDropdownChangesOnlyTheCarPlayDraft() {
        var snapshot = state()
        val product = snapshot.draft
        val environment = HostProtocolSettingsEnvironment(context, { snapshot }, { change ->
            snapshot = snapshot.copy(protocolSettings = snapshot.protocolSettings.applying(change))
        }, {}, HostProtocolSettingsOptions())
        val contribution = CarPlayProtocolSettingsContribution()
        fun dropdown() = contribution.build(HostProtocolSettingsSection.AUDIO, environment)
            .groups.single().items.single() as HostProtocolSettingsItemModel.Dropdown
        assertEquals(listOf("Automatic (PCM / Opus)", "PCM only"), dropdown().options)
        assertEquals(0, dropdown().selectedIndex)
        dropdown().onSelected(1)
        assertEquals(WirelessMicrophoneEncoding.PCM_ONLY,
            snapshot.protocolSettings.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
        assertEquals(1, dropdown().selectedIndex)
        assertEquals(product, snapshot.draft)
        dropdown().onSelected(0)
        assertEquals(WirelessMicrophoneEncoding.AUTOMATIC,
            snapshot.protocolSettings.require(CarPlaySettings.KEY).wirelessMicrophoneEncoding)
    }

    @Test
    fun hevcDefaultOffStillAllowsAnExplicitUserExperiment() {
        var snapshot = state().copy(protocolSettings = state().protocolSettings.with(CarPlaySettings.KEY, CarPlaySettings(hevcEnabled = false)))
        val environment = HostProtocolSettingsEnvironment(context, { snapshot }, { change ->
            snapshot = snapshot.copy(protocolSettings = snapshot.protocolSettings.applying(change))
        }, {}, HostProtocolSettingsOptions())
        val contribution = CarPlayProtocolSettingsContribution()
        fun toggle() = contribution.build(HostProtocolSettingsSection.DISPLAY, environment).groups.flatMap { it.items }
            .filterIsInstance<HostProtocolSettingsItemModel.Toggle>().single { it.label == context.getString(R.string.host_settings_hevc) }
        assertFalse(toggle().checked)
        toggle().onChanged(true)
        assertTrue(toggle().checked)
        assertTrue(snapshot.protocolSettings.require(CarPlaySettings.KEY).hevcEnabled)
    }

    @Test
    fun bluetoothAudioOptionUsesTheShortLocalizedLabel() {
        val contribution = CarPlayProtocolSettingsContribution()
        for ((locale, label) in listOf(java.util.Locale.SIMPLIFIED_CHINESE to "原车蓝牙", java.util.Locale.US to "Vehicle Bluetooth")) {
            val configuration = android.content.res.Configuration(context.resources.configuration).apply { setLocale(locale) }
            val localized = context.createConfigurationContext(configuration)
            val environment = HostProtocolSettingsEnvironment(
                context = localized, stateProvider = { state() }, onProtocolSettingsChanged = {}, onCommand = {},
                options = HostProtocolSettingsOptions(),
            )
            val mode = contribution.build(HostProtocolSettingsSection.AUDIO_OUTPUT, environment)
                .groups.single().items.filterIsInstance<HostProtocolSettingsItemModel.Segmented>().single()
            assertEquals(label, mode.options[1].label)
        }
    }

    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun bluetoothAudioToggleEditsOnlyTheCarPlayDraftAndExplainsItsAudioBoundary() {
        var state = state()
        val product = state.draft
        val contribution = CarPlayProtocolSettingsContribution()
        val environment = HostProtocolSettingsEnvironment(
            context = context,
            stateProvider = { state },
            onProtocolSettingsChanged = { change ->
                state = state.copy(protocolSettings = state.protocolSettings.applying(change))
            },
            onCommand = {},
            options = HostProtocolSettingsOptions(),
        )
        fun mode() = contribution.build(HostProtocolSettingsSection.AUDIO_OUTPUT, environment)
            .groups.single().items.filterIsInstance<HostProtocolSettingsItemModel.Segmented>().single()
        assertEquals(0, mode().selectedIndex)
        mode().onSelected(1)
        assertEquals(1, mode().selectedIndex)
        assertTrue(contribution.build(HostProtocolSettingsSection.AUDIO_OUTPUT, environment).groups.single().items
            .filterIsInstance<HostProtocolSettingsItemModel.Text>().single().value.contains("select the Bluetooth audio source"))
        assertEquals(product, state.draft)
        assertTrue(state.protocolSettings.require(CarPlaySettings.KEY).carBluetoothAudioEnabled)
        mode().onSelected(0)
        assertFalse(state.protocolSettings.require(CarPlaySettings.KEY).carBluetoothAudioEnabled)

    }

    @Test
    fun drivingControlEmitsTypedCarPlayValueWithoutGenericUiSchemaKnowledge() {
        var state = state()
        val intents = mutableListOf<HostUiCommand>()
        val contribution = CarPlayProtocolSettingsContribution()
        val environment = HostProtocolSettingsEnvironment(
            context = context,
            stateProvider = { state },
            onProtocolSettingsChanged = { change ->
                state = state.copy(
                    protocolSettings = state.protocolSettings.applying(change),
                )
                intents += HostSettingsCommand.ChangeProtocolSettings(change)
            },
            onCommand = intents::add,
            options = HostProtocolSettingsOptions(),
        )

        val model = contribution.build(
            HostProtocolSettingsSection.DRIVING,
            environment,
        )
        val driving = model.groups.single().items.single()
            as HostProtocolSettingsItemModel.Segmented
        driving.onSelected(
            driving.options.indexOfFirst { it.label.contains("Right") },
        )

        val change = intents.filterIsInstance<HostSettingsCommand.ChangeProtocolSettings>().single()
        assertTrue(state.protocolSettings.applying(change.change)
            .require(CarPlaySettings.KEY).rightHandDrive)
        assertTrue(
            contribution.build(
                HostProtocolSettingsSection.LOCATION,
                environment,
            ).groups.isEmpty(),
        )
    }

    @Test
    fun artworkModelOwnsAnImmutableByteSnapshot() {
        var state = state().copy(
            protocolUiState = carPlayUiState(artwork = byteArrayOf(1, 2, 3)),
        )
        val contribution = CarPlayProtocolSettingsContribution()
        val model = contribution.build(
            HostProtocolSettingsSection.IDENTITY,
            HostProtocolSettingsEnvironment(
                context = context,
                stateProvider = { state },
                onProtocolSettingsChanged = { change ->
                    state = state.copy(
                        protocolSettings = state.protocolSettings.applying(change),
                    )
                },
                onCommand = {},
                options = HostProtocolSettingsOptions(),
            ),
        )
        val editor = model.groups
            .flatMap { it.items }
            .filterIsInstance<HostProtocolSettingsItemModel.ArtworkEditor>()
            .single()

        val first = requireNotNull(editor.artworkBytes())
        first[0] = 99
        val second = requireNotNull(editor.artworkBytes())

        assertNotSame(first, second)
        assertTrue(second.contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun protocolUiStateDefensivelyCopiesArtworkAndSeparatesDisplayCopyFromStructure() {
        val original = byteArrayOf(1, 2, 3)
        val first = carPlayUiState(artwork = original)
        original[0] = 99
        val copy = requireNotNull(first.artworkBytes())
        assertTrue(copy.contentEquals(byteArrayOf(1, 2, 3)))

        val second = CarPlayProtocolSettingsUiState(
            displayPreview = "Changed summary",
            safeAreaSummary = "",
            assetsEditable = true,
            artwork = byteArrayOf(1, 2, 3),
            safeAreaEditor = null,
            advancedAudioMappingSupported = true,
            softwareHevcDecoderSupported = true,
        )

        assertEquals(first.structureKey, second.structureKey)
        assertFalse(first == second)
    }

    @Test
    fun dynamicStatusCopyDoesNotChangeTheProtocolStructureKey() {
        val first = carPlayUiState(
            displayPreview = "1280 × 720",
            safeAreaSummary = "Full screen",
        )
        val second = carPlayUiState(
            displayPreview = "1920 × 1080",
            safeAreaSummary = "Custom area",
        )

        assertEquals(first.structureKey, second.structureKey)
        assertFalse(first == second)
    }

    @Test
    fun editorAreaChangesDoNotChangeStructureButSourceSizeDoes() {
        val first = carPlayUiState(
            safeAreaEditor = HostSafeAreaEditorUiState(
                sourceSize = DisplaySize(1_000, 600),
                area = DisplayArea(100, 60, 900, 540),
            ),
        )
        val moved = carPlayUiState(
            safeAreaEditor = HostSafeAreaEditorUiState(
                sourceSize = DisplaySize(1_000, 600),
                area = DisplayArea(150, 60, 900, 540),
            ),
        )
        val resized = carPlayUiState(
            safeAreaEditor = HostSafeAreaEditorUiState(
                sourceSize = DisplaySize(1_200, 600),
                area = DisplayArea(150, 60, 900, 540),
            ),
        )

        assertEquals(first.structureKey, moved.structureKey)
        assertFalse(first == moved)
        assertFalse(first.structureKey == resized.structureKey)
    }

    private fun state(): HostSettingsUiState {
        val draft = ProductSettings(
            projection = ProjectionSettings(
                selectedProtocol = ProtocolId("carplay"),
                selectedMethodByProtocol =
                    mapOf(ProtocolId("carplay") to ConnectionMethodId("usb")),
            ),
            host = com.geekplay.configuration.HostSettings(

            ),
        )
        return HostSettingsUiState(
            productIdentity =
                com.geekplay.configuration.ProductIdentity("Test Product", "test-product"),
            draft = draft,
            protocolSettings =
                ProtocolSettingsSnapshot.EMPTY.with(CarPlaySettings.KEY, CarPlaySettings()),
            availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
            protocolUiState = carPlayUiState(),
            hotspotSummary = "",
            manualHotspotError = null,
            appVersionName = "",
            canExitApplication = false,
        )
    }

    private fun carPlayUiState(
        artwork: ByteArray? = null,
        displayPreview: String = "",
        safeAreaSummary: String = "",
        safeAreaEditor: HostSafeAreaEditorUiState? = null,
    ): CarPlayProtocolSettingsUiState = CarPlayProtocolSettingsUiState(
        displayPreview = displayPreview,
        safeAreaSummary = safeAreaSummary,
        assetsEditable = true,
        artwork = artwork,
        safeAreaEditor = safeAreaEditor,
        advancedAudioMappingSupported = true,
        softwareHevcDecoderSupported = true,
    )

}
