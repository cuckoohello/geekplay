package com.geekplay.protocol.carlife.ui

import com.geekplay.protocol.carlife.CARLIFE_PROTOCOL_ID
import com.geekplay.protocol.carlife.settings.CarLifeSettings
import com.geekplay.ui.host.HostProtocolSettingsChoiceModel
import com.geekplay.ui.host.HostProtocolSettingsContribution
import com.geekplay.ui.host.HostProtocolSettingsEnvironment
import com.geekplay.ui.host.HostProtocolSettingsGroupModel
import com.geekplay.ui.host.HostProtocolSettingsItemModel
import com.geekplay.ui.host.HostProtocolSettingsScreenModel
import com.geekplay.ui.host.HostProtocolSettingsSection

/**
 * CarLife-owned audio routing settings.
 *
 * CarLife and CarPlay keep separate values because each protocol negotiates its own audio path
 * with the phone during its handshake.
 */
class CarLifeProtocolSettingsContribution : HostProtocolSettingsContribution {
    override val protocolId = CARLIFE_PROTOCOL_ID

    override fun build(
        section: HostProtocolSettingsSection,
        environment: HostProtocolSettingsEnvironment,
    ): HostProtocolSettingsScreenModel {
        if (section != HostProtocolSettingsSection.AUDIO_OUTPUT) {
            return HostProtocolSettingsScreenModel.EMPTY
        }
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
