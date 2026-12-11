package com.geekplay.protocol.carplay.ui

import com.geekplay.protocol.carplay.CARPLAY_PROTOCOL_ID
import com.geekplay.ui.host.HostProtocolCommand
import com.geekplay.projection.ProtocolId
import com.geekplay.protocol.carplay.settings.CarPlayDock
import com.geekplay.protocol.carplay.settings.CarPlaySettings
import com.geekplay.configuration.VideoResolutionScale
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
import com.geekplay.ui.host.VideoResolutionLabels

class CarPlayProtocolSettingsUiState(
    val assetsEditable: Boolean,
    artwork: ByteArray?,
    val advancedAudioMappingSupported: Boolean,
    val softwareHevcDecoderSupported: Boolean,
    override val usesHostAudioOutput: Boolean = true,
) : HostProtocolSettingsUiState {
    override val reportsLocationSharingStatus: Boolean = true
    private val artworkSnapshot = artwork?.copyOf()
    override val structureKey: Any
        get() = StructureKey(
            assetsEditable = assetsEditable,
            artworkHash = artworkSnapshot?.contentHashCode(),
            advancedAudioMappingSupported = advancedAudioMappingSupported,
            softwareHevcDecoderSupported = softwareHevcDecoderSupported,
            usesHostAudioOutput = usesHostAudioOutput,
        )

    fun artworkBytes(): ByteArray? = artworkSnapshot?.copyOf()

    override fun equals(other: Any?): Boolean =
        other is CarPlayProtocolSettingsUiState &&
            assetsEditable == other.assetsEditable &&
            artworkSnapshot.contentEqualsNullable(other.artworkSnapshot) &&
            advancedAudioMappingSupported == other.advancedAudioMappingSupported &&
            softwareHevcDecoderSupported == other.softwareHevcDecoderSupported &&
            usesHostAudioOutput == other.usesHostAudioOutput

    override fun hashCode(): Int {
        var result = assetsEditable.hashCode()
        result = 31 * result + (artworkSnapshot?.contentHashCode() ?: 0)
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

}

/**
 * CarPlay owns the typed settings and immutable screen description.
 *
 * It deliberately does not create Android Views. Every UI pack reaches the same host renderer,
 * which applies its own palette and stable layout primitives to this protocol-owned model.
 */
class CarPlayProtocolSettingsContribution : HostProtocolSettingsContribution {
    override val protocolId = CARPLAY_PROTOCOL_ID

    override fun supports(section: HostProtocolSettingsSection): Boolean = when (section) {
        HostProtocolSettingsSection.DRIVING,
        HostProtocolSettingsSection.DISPLAY,
        HostProtocolSettingsSection.DISPLAY_LAYOUT,
        HostProtocolSettingsSection.AUDIO_OUTPUT,
        HostProtocolSettingsSection.IDENTITY,
        HostProtocolSettingsSection.DIAGNOSTICS,
        HostProtocolSettingsSection.ADVANCED
        -> true
        else -> false
    }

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
            HostProtocolSettingsSection.AUDIO -> emptyList()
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
                    label = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_frame_rate,
                    ),
                    values = CarPlaySettings.TARGET_VIDEO_FRAME_RATE_STEPS,
                    selected = carPlay.targetVideoFrameRate,
                    valueLabel = {
                        context.getString(
                            com.geekplay.ui.host.R.string.host_settings_fps,
                            it,
                        )
                    },
                    description = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_next_connection,
                    ),
                    onSelected = { update { settings ->
                        settings.copy(targetVideoFrameRate = it)
                    } },
                ),
                dropdown(
                    label = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_video_resolution,
                    ),
                    values = CarPlaySettings.DISPLAY_SCALE_STEPS_TENTHS,
                    selected = VideoResolutionScale.snap(carPlay.displayScaleTenths),
                    valueLabel = { VideoResolutionLabels.option(context, it) },
                    description = VideoResolutionLabels.description(
                        context,
                        carPlay.displayScaleTenths,
                    ),
                    dynamicDescriptionId = VIDEO_RESOLUTION_DESCRIPTION_ID,
                    onSelected = { update { settings -> settings.copy(displayScaleTenths = it) } },
                ),
                HostProtocolSettingsItemModel.Text(
                    value = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_video_resolution_note,
                        "CarPlay",
                    ),
                    sizeSp = 20f,
                ),
                HostProtocolSettingsItemModel.Toggle(
                    label = context.getString(R.string.host_settings_hevc),
                    description = context.getString(R.string.host_settings_hevc_description),
                    checked = carPlay.hevcEnabled,
                    onChanged = { update { settings -> settings.copy(hevcEnabled = it) } },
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
            ),
        ))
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
        val ui = environment.uiState(CarPlayProtocolSettingsUiState::class.java) ?: return null
        if (!ui.advancedAudioMappingSupported) return null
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
        val ui = environment.uiState(CarPlayProtocolSettingsUiState::class.java)
        val groups = mutableListOf(
            HostProtocolSettingsGroupModel(
                title = context.getString(R.string.host_settings_identity),
                description = context.getString(
                    R.string.host_settings_identity_description,
                ),
                items = listOf(
                    HostProtocolSettingsItemModel.Input(
                        label = context.getString(R.string.host_settings_oem_label),
                        value = carPlay.oemLabel,
                        onChanged = { update { settings ->
                            settings.copy(oemLabel = it)
                        } },
                    ),
                ),
            ),
        )
        if (ui != null) {
            groups += HostProtocolSettingsGroupModel(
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
            )
        }
        return groups
    }

    private fun advancedGroups(
        environment: HostProtocolSettingsEnvironment,
        carPlay: CarPlaySettings,
        update: ((CarPlaySettings) -> CarPlaySettings) -> Unit,
    ): List<HostProtocolSettingsGroupModel> {
        val context = environment.context
        val showCodec = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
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
        description: String? = null,
        dynamicDescriptionId: String? = null,
        topMarginDp: Int = 0,
        onSelected: (Int) -> Unit,
    ) = HostProtocolSettingsItemModel.Dropdown(
        label = label,
        options = values.map(valueLabel),
        selectedIndex = values.indexOf(selected),
        onSelected = { onSelected(values[it]) },
        description = description,
        dynamicDescriptionId = dynamicDescriptionId,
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

private const val VIDEO_RESOLUTION_DESCRIPTION_ID = "carplay.video-resolution-description"
