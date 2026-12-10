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
    val scopeLabel: String? = null,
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

    private fun connectionGroups(): List<HostSettingsGroup> = buildList {
        pages.connectionProtocolChoices().forEach { choice ->
            add(group("protocol-${choice.protocol.value}", choice.displayName, pages.protocolGroupNote(choice.protocol)) {
                pages.addProtocolConnectionSettings(it, choice)
            })
        }
        add(group("connection-status", R.string.host_settings_group_connection_status, R.string.host_settings_group_connection_status_note, context.getString(R.string.host_settings_scope_current)) {
            pages.addConnectionStatus(it)
            if (pages.sharedWirelessPresent()) pages.addSharedWireless(it)
        })
    }

    private fun drivingGroups(): List<HostSettingsGroup> =
        buildList {
            if (pages.drivingSidePresent()) {
                add(
                    group(
                        id = "driving-side",
                        title = R.string.host_settings_driving_side,
                        note = R.string.host_settings_group_driving_side_note,
                        scopeLabel = pages.selectedProtocolDisplayName(),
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
                add(group("hud", R.string.host_settings_hud, R.string.host_settings_group_hud_note, context.getString(R.string.host_settings_scope_vehicle)) { pages.addHud(it) })
            }
            if (pages.vehicleLightingPresent()) {
                add(
                    group(
                        id = "vehicle-lighting",
                        title = R.string.host_settings_group_lighting,
                        note = R.string.host_settings_group_lighting_note,
                        scopeLabel = context.getString(R.string.host_settings_scope_vehicle),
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
            ) { pages.addAppearance(it); pages.addFullscreen(it) },
        )
        add(
            group(
                id = "projection-quality",
                title = R.string.host_settings_group_display_quality,
                note = R.string.host_settings_group_display_quality_note,
                scopeLabel = if (pages.protocolSectionPresent(HostProtocolSettingsSection.DISPLAY)) {
                    pages.selectedProtocolDisplayName()?.let {
                        context.getString(R.string.host_settings_scope_shared_display, it)
                    }
                } else context.getString(R.string.host_settings_scope_shared),
            ) {
                pages.addProjectionQuality(it)
                pages.addProtocolDisplay(it, includeAdvancedCodec = false)
            },
        )
        pages.protocolSectionTitle(HostProtocolSettingsSection.DISPLAY_LAYOUT)?.let { title ->
            add(group("display-layout", title, context.getString(R.string.host_settings_group_display_layout_note), pages.selectedProtocolDisplayName()) {
                pages.addProtocolLayout(it)
            })
        }
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.SAFE_AREA)) {
            add(
                group(
                    id = "safe-area",
                    title = R.string.host_settings_safe_area,
                    note = R.string.host_settings_group_safe_area_note,
                    scopeLabel = pages.selectedProtocolDisplayName(),
                ) { pages.addSafeArea(it) },
            )
        }

    }

    private fun soundGroups(): List<HostSettingsGroup> = buildList {
        add(
            group(
                id = "audio-mixing",
                title = R.string.host_settings_group_audio,
                note = R.string.host_settings_group_audio_note,
            ) { pages.addAudioMixing(it) },
        )
        run {
            add(
                group(
                    id = "audio-output",
                    title = R.string.host_settings_group_audio_output,
                    note = R.string.host_settings_group_audio_output_note,
                    scopeLabel = context.getString(R.string.host_settings_scope_shared),
                ) { pages.addAudioChannelMapping(it); pages.addAudioChannels(it) },
            )
        }
        val protocolMicrophonePresent = pages.protocolSectionPresent(HostProtocolSettingsSection.AUDIO)
        if (pages.hostMicrophonePresent() || protocolMicrophonePresent) {
            add(
                group(
                    id = "microphone",
                    title = R.string.host_settings_group_microphone,
                    note = R.string.host_settings_group_microphone_note,
                    scopeLabel = if (protocolMicrophonePresent) {
                        "${pages.selectedProtocolDisplayName()} / ${context.getString(R.string.host_settings_scope_shared)}"
                    } else context.getString(R.string.host_settings_scope_shared),
                ) { pages.addAudioOutput(it) },
            )
        }
    }

    private fun systemGroups(): List<HostSettingsGroup> = buildList {
        add(group("startup", R.string.host_settings_startup, R.string.host_settings_group_startup_note) { pages.addStartup(it) })
        if (pages.canEnableNotificationControls()) {
            add(
                group(
                    "permissions",
                    R.string.host_settings_group_permissions,
                    R.string.host_settings_group_permissions_note,
                ) { pages.addPermissionActions(it) },
            )
        }
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.IDENTITY)) {
            add(group("identity", R.string.host_settings_group_identity, R.string.host_settings_group_identity_note, pages.selectedProtocolDisplayName()) { pages.addIdentity(it) })
        }
        add(group("language", R.string.host_settings_group_language, R.string.host_settings_group_language_note) { pages.addLanguage(it) })
        if (pages.headUnitStatusPresent()) {
            add(group("head-unit-status", R.string.host_settings_group_head_unit_status, R.string.host_settings_group_diagnostics_note, context.getString(R.string.host_settings_scope_vehicle)) { pages.addHeadUnitStatus(it) })
        }
        add(group("local-tools", R.string.host_settings_group_local_tools, R.string.host_settings_group_local_tools_note) { pages.addLocalTools(it) })
        if (pages.protocolSectionPresent(HostProtocolSettingsSection.ADVANCED)) {
            add(group("advanced", R.string.host_settings_group_advanced, R.string.host_settings_group_advanced_note, pages.selectedProtocolDisplayName()) { pages.addAdvanced(it) })
        }
        add(group("software-update", R.string.host_update_title, R.string.host_update_group_note, null) { pages.addSoftwareUpdate(it) })
        add(group("about", R.string.host_settings_group_about, R.string.host_settings_group_about_note, null) { pages.addAbout(it, includeExit = true) })
    }

    private fun group(
        id: String,
        title: Int,
        note: Int?,
        scopeLabel: String? = context.getString(R.string.host_settings_scope_shared),
        render: (android.widget.LinearLayout) -> Unit,
    ): HostSettingsGroup =
        HostSettingsGroup(
            id = id,
            title = context.getString(title),
            note = note?.let(context::getString),
            scopeLabel = scopeLabel,
            render = render,
        )

    /** Group whose title/note are already resolved (protocol-owned copy). */
    private fun group(
        id: String,
        title: String,
        note: String?,
        scopeLabel: String? = null,
        render: (android.widget.LinearLayout) -> Unit,
    ): HostSettingsGroup =
        HostSettingsGroup(id = id, title = title, note = note, scopeLabel = scopeLabel, render = render)
}
