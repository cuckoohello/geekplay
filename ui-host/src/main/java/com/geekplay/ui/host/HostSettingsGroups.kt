package com.geekplay.ui.host

import android.widget.LinearLayout

/**
 * Stable settings categories shared by every host UI.
 *
 * The enum only names the categories; the display copy and icon of each category stay in the UI
 * pack so a theme can rename them without changing navigation or persistence.
 */
enum class HostSettingsCategory {
    CONNECTION,
    DRIVING,
    DISPLAY,
    SOUND,
    SYSTEM,
}

/**
 * One selectable group inside a settings category.
 *
 * The three-pane settings layout shows every group of the current category as a list row and
 * renders exactly one group's rows in the detail pane. [id] is stable and persisted as the
 * navigation destination, so it must not change when copy or ordering changes.
 *
 * [note] is the short secondary line on the list row. It describes what the group contains; it is
 * never a current value, because a group holds several independent settings.
 */
data class HostSettingsGroup(
    val id: String,
    val title: String,
    val note: String?,
    val render: (LinearLayout) -> Unit,
) {
    init {
        require(id.isNotBlank()) { "Settings group id must not be blank" }
        require(title.isNotBlank()) { "Settings group title must not be blank" }
    }
}

/**
 * Builds the ordered group list of one category.
 *
 * A group is present only when it can actually render something, so the list stays honest for
 * unsupported vehicles, disabled protocols and empty sessions. Group ids are stable navigation
 * destinations and must not be reused for different content.
 */
class HostSettingsGroupCatalog(
    private val context: android.content.Context,
    private val pages: HostSettingsPages,
) {
    fun groups(category: HostSettingsCategory): List<HostSettingsGroup> =
        when (category) {
            HostSettingsCategory.CONNECTION -> connectionGroups()
            HostSettingsCategory.DRIVING -> drivingGroups()
            HostSettingsCategory.DISPLAY -> displayGroups()
            HostSettingsCategory.SOUND -> soundGroups()
            HostSettingsCategory.SYSTEM -> systemGroups()
        }

    private fun connectionGroups(): List<HostSettingsGroup> =
        buildList {
            if (pages.connectionStatusPresent()) {
                add(
                    group(
                        id = "connection-status",
                        title = R.string.host_settings_group_connection_status,
                        note = null,
                    ) { pages.addConnectionStatus(it) },
                )
            }
            pages.connectionProtocolChoices().forEach { choice ->
                add(
                    group(
                        id = "protocol-${choice.protocol.value}",
                        title = choice.displayName,
                        note = pages.protocolGroupNote(choice.protocol),
                    ) { pages.addProtocolConnectionSettings(it, choice) },
                )
            }
            if (pages.sharedWirelessPresent()) {
                add(
                    group(
                        id = "wireless-network",
                        title = R.string.host_settings_group_wireless,
                        note = R.string.host_settings_group_wireless_note,
                    ) { pages.addSharedWireless(it) },
                )
            }
        }

    private fun drivingGroups(): List<HostSettingsGroup> =
        buildList {
            if (pages.drivingSidePresent()) {
                add(
                    group(
                        id = "driving-side",
                        title = R.string.host_settings_driving_side,
                        note = R.string.host_settings_group_driving_side_note,
                    ) { pages.addDrivingSide(it) },
                )
            }
            add(
                group(
                    id = "steering-wheel",
                    title = R.string.host_settings_group_steering,
                    note = R.string.host_settings_group_steering_note,
                ) { pages.addSteeringWheelControls(it) },
            )
            add(
                group(
                    id = "gestures",
                    title = R.string.host_settings_group_gestures,
                    note = R.string.host_settings_group_gestures_note,
                ) { pages.addGestures(it) },
            )
            add(
                group(
                    id = "location",
                    title = R.string.host_settings_group_location,
                    note = R.string.host_settings_group_location_note,
                ) { pages.addLocation(it) },
            )
            if (pages.hudPresent()) {
                add(group("hud", R.string.host_settings_hud, null) { pages.addHud(it) })
            }
            if (pages.vehicleLightingPresent()) {
                add(
                    group(
                        id = "vehicle-lighting",
                        title = R.string.host_settings_group_lighting,
                        note = R.string.host_settings_group_lighting_note,
                    ) { pages.addVehicleLighting(it) },
                )
            }
        }

    private fun displayGroups(): List<HostSettingsGroup> = buildList {
        add(
            group(
                id = "appearance",
                title = R.string.host_settings_group_appearance,
                note = R.string.host_settings_group_appearance_note,
            ) { pages.addAppearance(it) },
        )
        add(
            group(
                id = "projection-quality",
                title = R.string.host_settings_group_display_quality,
                note = R.string.host_settings_group_display_quality_note,
            ) {
                pages.addProjectionQuality(it)
                pages.addProtocolDisplay(it, includeAdvancedCodec = true)
            },
        )
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.SAFE_AREA)) {
            add(
                group(
                    id = "safe-area",
                    title = R.string.host_settings_safe_area,
                    note = R.string.host_settings_group_safe_area_note,
                ) { pages.addSafeArea(it) },
            )
        }
        add(
            group(
                id = "system-bars",
                title = R.string.host_settings_group_system_bars,
                note = R.string.host_settings_group_system_bars_note,
            ) { pages.addFullscreen(it) },
        )
    }

    private fun soundGroups(): List<HostSettingsGroup> = buildList {
        add(
            group(
                id = "audio-mixing",
                title = R.string.host_settings_group_audio,
                note = R.string.host_settings_group_audio_note,
            ) { pages.addAudioMixing(it) },
        )
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.AUDIO_OUTPUT)) {
            add(
                group(
                    id = "audio-output",
                    title = R.string.host_settings_group_audio_output,
                    note = R.string.host_settings_group_audio_output_note,
                ) { pages.addAudioChannelMapping(it) },
            )
        }
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.AUDIO)) {
            add(
                group(
                    id = "microphone",
                    title = R.string.host_settings_group_microphone,
                    note = R.string.host_settings_group_microphone_note,
                ) { pages.addAudioOutput(it) },
            )
        }
    }

    private fun systemGroups(): List<HostSettingsGroup> =
        buildList {
            add(
                group(
                    id = "language",
                    title = R.string.host_settings_group_language,
                    note = R.string.host_settings_group_language_note,
                ) { pages.addLanguage(it) },
            )
            if (pages.protocolSectionPresent(HostProtocolSettingsSection.IDENTITY)) {
                add(
                    group(
                        id = "identity",
                        title = R.string.host_settings_group_identity,
                        note = R.string.host_settings_group_identity_note,
                    ) { pages.addIdentity(it) },
                )
            }
            add(
                group(
                    id = "startup",
                    title = R.string.host_settings_startup,
                    note = R.string.host_settings_group_startup_note,
                ) { pages.addStartup(it) },
            )
            if (pages.headUnitStatusPresent()) {
                add(
                    group(
                        id = "head-unit-status",
                        title = R.string.host_settings_group_head_unit_status,
                        note = R.string.host_settings_group_diagnostics_note,
                    ) { pages.addHeadUnitStatus(it) },
                )
            }
            add(
                group(
                    id = "local-tools",
                    title = R.string.host_settings_group_local_tools,
                    note = null,
                ) { pages.addLocalTools(it) },
            )
            if (pages.protocolSectionPresent(HostProtocolSettingsSection.ADVANCED)) {
                add(
                    group(
                        id = "advanced",
                        title = R.string.host_settings_group_advanced,
                        note = R.string.host_settings_group_advanced_note,
                    ) { pages.addAdvanced(it) },
                )
            }
            add(
                group(
                    id = "about",
                    title = R.string.host_settings_group_about,
                    note = R.string.host_settings_group_about_note,
                ) { pages.addAbout(it, includeExit = false) },
            )
            if (pages.exitPresent()) {
                add(
                    group(
                        id = "exit",
                        title = R.string.host_settings_group_exit,
                        note = R.string.host_settings_group_exit_note,
                    ) { pages.addExit(it) },
                )
            }
        }

    private fun group(
        id: String,
        title: Int,
        note: Int?,
        render: (android.widget.LinearLayout) -> Unit,
    ): HostSettingsGroup =
        HostSettingsGroup(
            id = id,
            title = context.getString(title),
            note = note?.let(context::getString),
            render = render,
        )

    /** Group whose title/note are already resolved (protocol-owned copy). */
    private fun group(
        id: String,
        title: String,
        note: String?,
        render: (android.widget.LinearLayout) -> Unit,
    ): HostSettingsGroup =
        HostSettingsGroup(id = id, title = title, note = note, render = render)
}
