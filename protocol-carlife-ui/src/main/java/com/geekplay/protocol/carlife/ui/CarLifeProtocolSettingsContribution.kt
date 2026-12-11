package com.geekplay.protocol.carlife.ui

import com.geekplay.configuration.VideoResolutionScale
import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.ui.host.HostProtocolSettingsChoiceModel
import com.geekplay.ui.host.HostProtocolSettingsContribution
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsGroupModel
import com.geekplay.ui.host.HostProtocolSettingsItemModel
import com.geekplay.ui.host.HostProtocolSettingsScreenModel
import com.geekplay.ui.host.HostProtocolSettingsSection
import com.geekplay.ui.host.VideoResolutionLabels

/**
 * CarLife-owned display and audio routing settings.
 *
 * CarLife and CarPlay keep separate values because each protocol negotiates its own audio path
 * and encoder canvas with the phone during its handshake.
 */
class CarLifeProtocolSettingsContribution : HostProtocolSettingsContribution {
    override val protocolId = CARLIFE_PROTOCOL_ID

    override fun supports(section: HostProtocolSettingsSection): Boolean = when (section) {
        HostProtocolSettingsSection.DISPLAY,
        HostProtocolSettingsSection.AUDIO_OUTPUT
        -> true
        else -> false
    }

    override fun build(
        section: HostProtocolSettingsSection,
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel = when (section) {
        HostProtocolSettingsSection.DISPLAY -> displayGroups(environment)
        HostProtocolSettingsSection.AUDIO_OUTPUT -> audioOutputGroups(environment)
        else -> HostProtocolSettingsScreenModel.EMPTY
    }

    private fun displayGroups(
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel {
        val context = environment.context
        val settings = environment.state.protocolSettings.require(CarLifeSettings.KEY)
        val steps = CarLifeSettings.VIDEO_SCALE_STEPS_TENTHS
        val items = listOf(
            HostProtocolSettingsItemModel.Dropdown(
                label = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_frame_rate,
                ),
                options = CarLifeSettings.TARGET_VIDEO_FRAME_RATE_STEPS.map {
                    context.getString(
                        com.geekplay.ui.host.R.string.host_settings_fps,
                        it,
                    )
                },
                selectedIndex = CarLifeSettings.TARGET_VIDEO_FRAME_RATE_STEPS.indexOf(
                    settings.targetVideoFrameRate,
                ),
                description = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_next_connection,
                ),
                onSelected = { index ->
                    environment.change(CarLifeSettings.KEY) { current ->
                        current.copy(
                            targetVideoFrameRate =
                                CarLifeSettings.TARGET_VIDEO_FRAME_RATE_STEPS[index],
                        )
                    }
                },
            ),
            HostProtocolSettingsItemModel.Dropdown(
                label = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_video_resolution,
                ),
                options = steps.map { VideoResolutionLabels.option(context, it) },
                selectedIndex = steps.indexOf(
                    VideoResolutionScale.snap(settings.videoScaleTenths),
                ),
                description = VideoResolutionLabels.description(
                    context,
                    settings.videoScaleTenths,
                ),
                dynamicDescriptionId = VIDEO_RESOLUTION_DESCRIPTION_ID,
                onSelected = { index ->
                    environment.change(CarLifeSettings.KEY) { current ->
                        current.copy(videoScaleTenths = steps[index])
                    }
                },
            ),
            HostProtocolSettingsItemModel.Text(
                value = context.getString(
                    com.geekplay.ui.host.R.string.host_settings_video_resolution_note,
                    "CarLife",
                ),
                sizeSp = 20f,
            ),
        )
        return HostProtocolSettingsScreenModel(
            listOf(
                HostProtocolSettingsGroupModel(
                    title = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_group_display_quality,
                    ),
                    items = items,
                ),
            ),
        )
    }

    private fun audioOutputGroups(
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel {
        val context = environment.context
        val settings = environment.state.protocolSettings.require(CarLifeSettings.KEY)
        fun update(transform: (CarLifeSettings) -> CarLifeSettings) {
            environment.change(CarLifeSettings.KEY, transform)
        }
        return HostProtocolSettingsScreenModel(
            listOf(
                HostProtocolSettingsGroupModel(
                    title = context.getString(
                        com.geekplay.ui.host.R.string.host_settings_group_audio_output,
                    ),
                    items = listOf(
                        HostProtocolSettingsItemModel.Segmented(
                            label = context.getString(
                                R.string.carlife_settings_audio_output_mode,
                            ),
                            options = listOf(
                                HostProtocolSettingsChoiceModel(
                                    context.getString(
                                        R.string.carlife_settings_audio_output_projection,
                                    ),
                                ),
                                HostProtocolSettingsChoiceModel(
                                    context.getString(
                                        R.string.carlife_settings_audio_output_bluetooth,
                                    ),
                                ),
                            ),
                            selectedIndex = if (settings.carBluetoothAudioEnabled) 1 else 0,
                            onSelected = { index ->
                                update { current ->
                                    current.copy(carBluetoothAudioEnabled = index == 1)
                                }
                            },
                        ),
                        HostProtocolSettingsItemModel.Text(
                            value = context.getString(
                                if (settings.carBluetoothAudioEnabled) {
                                    R.string.carlife_settings_audio_output_bluetooth_description
                                } else {
                                    R.string.carlife_settings_audio_output_projection_description
                                },
                            ),
                            sizeSp = 22f,
                        ),
                    ),
                ),
            ),
        )
    }
}

private const val VIDEO_RESOLUTION_DESCRIPTION_ID = "carlife.video-resolution-description"
