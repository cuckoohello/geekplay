package com.geekplay.protocol.carplay.ui

import com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID
import com.geekplay.ui.host.HostProtocolCommand
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.protocol.carplay.settings.PhysicalSizeBasis
import com.geekplay.ui.host.HostProtocolSettingsActionModel
import com.geekplay.ui.host.HostProtocolSettingsActionOrientation
import com.geekplay.ui.host.HostProtocolSettingsChoiceModel
import com.geekplay.ui.host.HostProtocolSettingsContribution
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsGroupModel
import com.geekplay.ui.host.HostProtocolSettingsItemModel
import com.geekplay.ui.host.HostProtocolSettingsScreenModel
import com.geekplay.ui.host.HostProtocolSettingsSection
import com.geekplay.ui.host.HostProtocolSettingsUiState
import com.geekplay.ui.host.HostSafeAreaEditorUiState
import com.geekplay.ui.host.HostMicrophoneTestUiState
import com.geekplay.vehicle.DisplaySize

class CarPlayProtocolSettingsUiState(
    val displayPreview: String,
    val safeAreaSummary: String,
    val assetsEditable: Boolean,
    artwork: ByteArray?,
    val safeAreaEditor: HostSafeAreaEditorUiState?,
    val microphone: HostMicrophoneTestUiState,
    val advancedAudioMappingSupported: Boolean,
    val softwareHevcDecoderSupported: Boolean,
    override val usesHostAudioOutput: Boolean = true,
) : HostProtocolSettingsUiState {
    override val reportsLocationSharingStatus: Boolean = true
    private val artworkSnapshot = artwork?.copyOf()
    override val editor: HostSafeAreaEditorUiState?
        get() = safeAreaEditor
    override val structureKey: Any
        get() = StructureKey(
            assetsEditable = assetsEditable,
            artworkHash = artworkSnapshot?.contentHashCode(),
            safeAreaEditorSourceSize = safeAreaEditor?.sourceSize,
            microphoneEnabled = microphone.enabled,
            microphoneRunning = microphone.running,
            advancedAudioMappingSupported = advancedAudioMappingSupported,
            softwareHevcDecoderSupported = softwareHevcDecoderSupported,
            usesHostAudioOutput = usesHostAudioOutput,
        )

    fun artworkBytes(): ByteArray? = artworkSnapshot?.copyOf()

    override fun equals(other: Any?): Boolean =
        other is CarPlayProtocolSettingsUiState &&
            displayPreview == other.displayPreview &&
            safeAreaSummary == other.safeAreaSummary &&
            assetsEditable == other.assetsEditable &&
            artworkSnapshot.contentEqualsNullable(other.artworkSnapshot) &&
            safeAreaEditor == other.safeAreaEditor &&
            microphone == other.microphone &&
            advancedAudioMappingSupported == other.advancedAudioMappingSupported &&
            softwareHevcDecoderSupported == other.softwareHevcDecoderSupported &&
            usesHostAudioOutput == other.usesHostAudioOutput

    override fun hashCode(): Int {
        var result = displayPreview.hashCode()
        result = 31 * result + safeAreaSummary.hashCode()
        result = 31 * result + assetsEditable.hashCode()
        result = 31 * result + (artworkSnapshot?.contentHashCode() ?: 0)
        result = 31 * result + (safeAreaEditor?.hashCode() ?: 0)
        result = 31 * result + microphone.hashCode()
        result = 31 * result + advancedAudioMappingSupported.hashCode()
        result = 31 * result + softwareHevcDecoderSupported.hashCode()
        result = 31 * result + usesHostAudioOutput.hashCode()
        return result
    }

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
        when {
            this == null -> other == null
            other == null -> false
            else -> contentEquals(other)
        }

    private data class StructureKey(
        val assetsEditable: Boolean,
        val artworkHash: Int?,
        val safeAreaEditorSourceSize: DisplaySize?,
        val microphoneEnabled: Boolean,
        val microphoneRunning: Boolean,
        val advancedAudioMappingSupported: Boolean,
        val softwareHevcDecoderSupported: Boolean,
        val usesHostAudioOutput: Boolean,
    )
}

sealed interface CarPlayHostCommand : HostProtocolCommand {
    override val protocolId: ProtocolId
        get() = CARPLAY_PROTOCOL_ID

    data object ChooseArtwork : CarPlayHostCommand

    data object UseDefaultArtwork : CarPlayHostCommand

    data object OpenSafeAreaEditor : CarPlayHostCommand

    data object ResetSafeArea : CarPlayHostCommand

    data object ToggleMicrophoneTest : CarPlayHostCommand
}

/**
 * CarPlay owns the typed settings and immutable screen description.
 *
 * It deliberately does not create Android Views. Every UI pack reaches the same host renderer,
 * which applies its own palette and stable layout primitives to this protocol-owned model.
 */
class CarPlayProtocolSettingsContribution : HostProtocolSettingsContribution {
    override val protocolId = CARPLAY_PROTOCOL_ID

    override fun build(
        section: HostProtocolSettingsSection,
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel {
        val context = environment.context
        val state = environment.state
        val carPlay = state.protocolSettings.require(CarPlaySettings.KEY)
        fun update(transform: (CarPlaySettings) -> CarPlaySettings) {
            environment.change(CarPlaySettings.KEY, transform)
        }

        val groups = when (section) {
            HostProtocolSettingsSection.DRIVING -> listOf(
                HostProtocolSettingsGroupModel(
                    title = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_driving_side,
                    ),
                    items = listOf(
                        segmented(
                            label = context.getString(
                                com.geekplay.ui.host.R.string.host_settings_driving_side,
                            ),
                            options = listOf(
                                false to context.getString(
                                    R.string.host_settings_left_hand_drive,
                                ),
                                true to context.getString(
                                    R.string.host_settings_right_hand_drive,
                                ),
                            ),
                            selected = carPlay.rightHandDrive,
                            onSelected = { update { settings ->
                                settings.copy(rightHandDrive = it)
                            } },
                        ),
                    ),
                ),
            )
            HostProtocolSettingsSection.LOCATION -> emptyList()
            HostProtocolSettingsSection.DISPLAY ->
                displayGroups(environment, carPlay, ::update)
            HostProtocolSettingsSection.DISPLAY_LAYOUT ->
                layoutGroups(environment, carPlay, ::update)
            HostProtocolSettingsSection.SAFE_AREA ->
                safeAreaGroups(environment, carPlay, ::update)
            HostProtocolSettingsSection.AUDIO ->
                if (environment.carPlayUiState().usesHostAudioOutput) audioGroups(environment, carPlay, ::update)
                else emptyList()
            HostProtocolSettingsSection.AUDIO_OUTPUT ->
                audioOutputGroups(environment, carPlay, ::update)
            HostProtocolSettingsSection.IDENTITY ->
                identityGroups(environment, carPlay, ::update)
            HostProtocolSettingsSection.DIAGNOSTICS -> listOf(
                HostProtocolSettingsGroupModel(
                    title = context.getString(
                        R.string.host_settings_carplay_diagnostics,
                    ),
                    items = listOf(
                        HostProtocolSettingsItemModel.Toggle(
                            label = context.getString(
                                R.string.host_settings_audio_capture,
                            ),
                            description = context.getString(
                                R.string.host_settings_audio_capture_description,
                            ),
                            checked = carPlay.audioPacketCaptureEnabled,
                            onChanged = { update { settings ->
                                settings.copy(audioPacketCaptureEnabled = it)
                            } },
                        ),
                    ),
                ),
            )
            HostProtocolSettingsSection.ADVANCED ->
                advancedGroups(environment, carPlay, ::update)
        }
        return HostProtocolSettingsScreenModel(groups)
    }

    private fun displayGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        return listOf(HostProtocolSettingsGroupModel(
            title = context.getString(com.geekplay.ui.host.R.string.host_settings_display_geometry),
            items = listOf(
                dropdown(
                    label = context.getString(R.string.host_settings_display_scale),
                    values = (CarPlaySettings.MIN_DISPLAY_SCALE_TENTHS..CarPlaySettings.MAX_DISPLAY_SCALE_TENTHS).toList(),
                    selected = carPlay.displayScaleTenths,
                    valueLabel = { context.getString(com.geekplay.ui.host.R.string.host_settings_percent, it * 10) },
                    onSelected = { update { settings -> settings.copy(displayScaleTenths = it) } },
                ),
                HostProtocolSettingsItemModel.Toggle(
                    label = context.getString(R.string.host_settings_hevc),
                    description = context.getString(R.string.host_settings_hevc_description),
                    checked = carPlay.hevcEnabled,
                    onChanged = { update { settings -> settings.copy(hevcEnabled = it) } },
                ),
                HostProtocolSettingsItemModel.Status(
                    title = context.getString(R.string.host_settings_display_preview),
                    value = environment.carPlayUiState().displayPreview,
                    dynamicId = DISPLAY_PREVIEW_DYNAMIC_ID,
                ),
            ),
        ))
    }

    private fun layoutGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        return listOf(HostProtocolSettingsGroupModel(
            title = context.getString(R.string.host_settings_carplay_layout),
            items = listOf(
            segmented(
                label = context.getString(R.string.host_settings_carplay_dock),
                options = listOf(
                    CarPlayDock.AUTOMATIC to context.getString(
                        R.string.host_settings_carplay_dock_automatic,
                    ),
                    CarPlayDock.DRIVER_SIDE to context.getString(
                        R.string.host_settings_carplay_dock_driver_side,
                    ),
                    CarPlayDock.BOTTOM to context.getString(
                        R.string.host_settings_carplay_dock_bottom,
                    ),
                ),
                selected = carPlay.dock,
                topMarginDp = 0,
                onSelected = { update { settings -> settings.copy(dock = it) } },
            ),
            HostProtocolSettingsItemModel.Text(
                value = context.getString(
                    R.string.host_settings_carplay_dock_description,
                ),
                topMarginDp = 6,
            ),
            segmented(
                label = context.getString(
                    R.string.host_settings_physical_size_basis,
                ),
                options = listOf(
                    PhysicalSizeBasis.WIDTH to context.getString(
                        R.string.host_settings_width,
                    ),
                    PhysicalSizeBasis.HEIGHT to context.getString(
                        R.string.host_settings_height,
                    ),
                ),
                selected = carPlay.physicalSizeBasis,
                topMarginDp = 0,
                onSelected = { update { settings ->
                    settings.copy(physicalSizeBasis = it)
                } },
            ),
            dropdown(
                label = context.getString(R.string.host_settings_physical_length),
                values = (
                    CarPlaySettings.MIN_PHYSICAL_SIZE_MM..
                        CarPlaySettings.MAX_PHYSICAL_SIZE_MM
                    step CarPlaySettings.PHYSICAL_SIZE_STEP_MM
                    ).toList(),
                selected = carPlay.widthPhysicalMm,
                valueLabel = {
                    context.getString(R.string.host_settings_millimeters, it)
                },
                onSelected = { update { settings ->
                    settings.copy(widthPhysicalMm = it)
                } },
                topMarginDp = 0,
            ),
            ),
        ))
    }

    private fun safeAreaGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val ui = environment.carPlayUiState()
        return listOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_safe_area,
                ),
                items = listOf(
                    HostProtocolSettingsItemModel.Status(
                        title = context.getString(
                            R.string.host_settings_safe_area_current,
                        ),
                        value = ui.safeAreaSummary,
                        dynamicId = SAFE_AREA_SUMMARY_DYNAMIC_ID,
                    ),
                    HostProtocolSettingsItemModel.Action(
                        HostProtocolSettingsActionModel(
                            label = context.getString(R.string.host_settings_safe_area_set),
                            buttonLabel = context.getString(com.geekplay.ui.host.R.string.host_settings_adjust),
                            enabled = ui.assetsEditable,
                            onClick = { environment.onCommand(CarPlayHostCommand.OpenSafeAreaEditor) },
                        ),
                    ),
                    HostProtocolSettingsItemModel.Action(
                        HostProtocolSettingsActionModel(
                            label = context.getString(R.string.host_settings_safe_area_reset),
                            buttonLabel = context.getString(com.geekplay.ui.host.R.string.host_settings_restore),
                            enabled = ui.assetsEditable,
                            onClick = { environment.onCommand(CarPlayHostCommand.ResetSafeArea) },
                        ),
                    ),
                    HostProtocolSettingsItemModel.Toggle(
                        label = context.getString(
                            R.string.host_settings_safe_area_draw_outside,
                        ),
                        description = context.getString(
                            R.string.host_settings_safe_area_draw_outside_description,
                        ),
                        checked = carPlay.safeAreaDrawOutside,
                        onChanged = { update { settings ->
                            settings.copy(safeAreaDrawOutside = it)
                        } },
                        topMarginDp = 12,
                    ),
                ),
            ),
        )
    }

    private fun audioGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val microphone = environment.carPlayUiState().microphone
        val items = mutableListOf<HostProtocolSettingsItemModel>(
            HostProtocolSettingsItemModel.Slider(
                label = context.getString(R.string.host_settings_microphone_gain),
                values = (
                    CarPlaySettings.MIN_MICROPHONE_GAIN_PERCENT..
                        CarPlaySettings.MAX_MICROPHONE_GAIN_PERCENT
                    ).toList(),
                selected = carPlay.microphoneGainPercent,
                valueLabel = {
                    context.getString(R.string.host_settings_multiplier, it / 100.0)
                },
                onSelected = { update { settings ->
                    settings.copy(microphoneGainPercent = it)
                } },
            ),
            HostProtocolSettingsItemModel.Action(
                model = HostProtocolSettingsActionModel(
                    label = context.getString(
                        if (microphone.running) {
                            R.string.host_settings_microphone_stop
                        } else {
                            R.string.host_settings_microphone_test
                        },
                    ),
                    primary = microphone.running,
                    enabled = microphone.enabled || microphone.running,
                    onClick = {
                        environment.onCommand(CarPlayHostCommand.ToggleMicrophoneTest)
                    },
                ),
                topMarginDp = 12,
            ),
            HostProtocolSettingsItemModel.MicrophoneMeter(
                state = microphone,
                topMarginDp = 10,
            ),
        )
        return listOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(R.string.host_settings_carplay_audio),
                items = items,
            ),
        )
    }

    private fun audioOutputGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val items = mutableListOf<HostProtocolSettingsItemModel>(
            segmented(
                label = context.getString(R.string.host_settings_audio_output_mode),
                options = listOf(
                    false to context.getString(R.string.host_settings_audio_output_projection),
                    true to context.getString(R.string.host_settings_audio_output_bluetooth),
                ),
                selected = carPlay.carBluetoothAudioEnabled,
                onSelected = { update { settings -> settings.copy(carBluetoothAudioEnabled = it) } },
            ),
            HostProtocolSettingsItemModel.Text(
                value = context.getString(if (carPlay.carBluetoothAudioEnabled) {
                    R.string.host_settings_car_bluetooth_audio_description
                } else R.string.host_settings_audio_output_projection_description),
                sizeSp = 22f,
            ),
        )
        audioMappingControl(environment, carPlay, update)?.let { items += it.copy(topMarginDp = 14) }
        return listOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_group_audio_output,
                ),
                items = items,
            ),
        )
    }

    private fun audioMappingControl(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): HostProtocolSettingsItemModel.Toggle? {
        if (!environment.carPlayUiState().advancedAudioMappingSupported) return null
        return HostProtocolSettingsItemModel.Toggle(
            label = environment.context.getString(R.string.host_settings_advanced_audio_mapping),
            description = environment.context.getString(
                R.string.host_settings_advanced_audio_mapping_description,
            ),
            checked = carPlay.advancedAudioChannelMapping,
            onChanged = { update { settings -> settings.copy(advancedAudioChannelMapping = it) } },
        )
    }

    private fun identityGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val ui = environment.carPlayUiState()
        return listOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(R.string.host_settings_identity),
                description = context.getString(
                    R.string.host_settings_identity_description,
                ),
                items = listOf(
                    HostProtocolSettingsItemModel.Input(
                        label = context.getString(
                            R.string.host_settings_manufacturer,
                        ),
                        value = carPlay.manufacturer,
                        onChanged = { update { settings ->
                            settings.copy(manufacturer = it)
                        } },
                    ),
                    HostProtocolSettingsItemModel.Input(
                        label = context.getString(R.string.host_settings_model),
                        value = carPlay.model,
                        onChanged = { update { settings -> settings.copy(model = it) } },
                        topMarginDp = 10,
                    ),
                    HostProtocolSettingsItemModel.Input(
                        label = context.getString(R.string.host_settings_oem_label),
                        value = carPlay.oemLabel,
                        onChanged = { update { settings ->
                            settings.copy(oemLabel = it)
                        } },
                        topMarginDp = 10,
                    ),
                ),
            ),
            HostProtocolSettingsGroupModel(
                title = context.getString(R.string.host_settings_airplay_icon),
                items = listOf(
                    HostProtocolSettingsItemModel.ArtworkEditor(
                        label = context.getString(R.string.host_settings_airplay_icon),
                        artwork = ui.artworkBytes(),
                        editable = ui.assetsEditable,
                        chooseAction = HostProtocolSettingsActionModel(
                            label = context.getString(
                                R.string.host_settings_choose_image,
                            ),
                            primary = true,
                            enabled = ui.assetsEditable,
                            onClick = {
                                environment.onCommand(
                                    CarPlayHostCommand.ChooseArtwork,
                                )
                            },
                        ),
                        resetAction = HostProtocolSettingsActionModel(
                            label = context.getString(
                                R.string.host_settings_default_icon,
                            ),
                            enabled = ui.assetsEditable,
                            onClick = {
                                environment.onCommand(
                                    CarPlayHostCommand.UseDefaultArtwork,
                                )
                            },
                        ),
                        topMarginDp = 10,
                    ),
                ),
            ),
        )
    }

    private fun advancedGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val showCodec = environment.carPlayUiState().softwareHevcDecoderSupported
        val items = mutableListOf<HostProtocolSettingsItemModel>()
        if (showCodec) {
            items += HostProtocolSettingsItemModel.Toggle(
                label = context.getString(R.string.host_settings_hevc_software),
                description = context.getString(
                    R.string.host_settings_hevc_software_description,
                ),
                checked = carPlay.hevcSoftwareDecoderEnabled,
                onChanged = { update { settings ->
                    settings.copy(hevcSoftwareDecoderEnabled = it)
                } },
            )
        }
        if (items.isEmpty()) return emptyList()
        return listOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(R.string.host_settings_advanced),
                description = context.getString(
                    R.string.host_settings_advanced_description,
                ),
                items = items,
            ),
        )
    }

    private fun dropdown(
        label: String,
        values: List<Int>,
        selected: Int,
        valueLabel: (Int) -> String,
        topMarginDp: Int = 0,
        onSelected: (Int) -> Unit,
    ) = HostProtocolSettingsItemModel.Dropdown(
        label = label,
        options = values.map(valueLabel),
        selectedIndex = values.indexOf(selected),
        onSelected = { onSelected(values[it]) },
        topMarginDp = topMarginDp,
    )

    private fun <Value : Any> segmented(
        label: String,
        options: List<Pair<Value, String>>,
        selected: Value,
        topMarginDp: Int = 0,
        onSelected: (Value) -> Unit,
    ): HostProtocolSettingsItemModel.Segmented {
        val selectedIndex = options.indexOfFirst { it.first == selected }
        require(selectedIndex >= 0) { "Selected CarPlay setting must be an option" }
        return HostProtocolSettingsItemModel.Segmented(
            label = label,
            options = options.map { HostProtocolSettingsChoiceModel(it.second) },
            selectedIndex = selectedIndex,
            onSelected = { onSelected(options[it].first) },
            topMarginDp = topMarginDp,
        )
    }
}

private fun HostProtocolSettingsEnvironment.carPlayUiState(): CarPlayProtocolSettingsUiState =
    requireNotNull(uiState(CarPlayProtocolSettingsUiState::class.java)) {
        "CarPlay settings contribution requires CarPlayProtocolSettingsUiState"
    }

private const val DISPLAY_PREVIEW_DYNAMIC_ID = "carplay.display-preview"
private const val SAFE_AREA_SUMMARY_DYNAMIC_ID = "carplay.safe-area-summary"
