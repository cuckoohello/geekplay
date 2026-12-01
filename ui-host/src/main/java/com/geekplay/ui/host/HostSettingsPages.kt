package com.geekplay.ui.host

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ManualHotspotBand
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionLocationSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInputCommand

enum class HostSettingsDynamicView {
    CONNECTION_STATUS,
    CONNECTION_DETAIL,
    HOTSPOT_STATUS,
    STARTUP_AUTO_START,
    MORE_GESTURES,
    TARGET_FRAME_RATE,
    HIDE_TOP_BAR,
    HIDE_BOTTOM_BAR,
    MAIN_AUDIO_BUFFER,
    NAVIGATION_DUCKING,
    MEDIA_METRICS,
    DEBUG_LOGS,
    MICROPHONE_METER,
    DAYTIME_RUNNING_LIGHT,
    HEAD_UNIT_DIAGNOSTICS_STATUS,
    HEAD_UNIT_DIAGNOSTICS_REFRESH,
    PROJECTION_CONTROLLER_STATUS,
    PROJECTION_CONTROLLER_REFRESH,
    PROJECTION_CONTROLLER_RESTORE,
    LOCATION_REPORTING,
    STEERING_WHEEL_LEARNING,
}

private data class HostSettingsDynamicDiagnosticRow(
    val owner: HostSettingsDynamicView,
    val index: Int,
)

class HostSettingsPages(
    private val context: Context,
    private val controls: HostSettingsControls,
    private val state: () -> HostSettingsUiState,
    private val onProtocolEnabledChanged: (
        ProtocolId,
        Boolean,
    ) -> Unit,
    private val onConnectionKindEnabledChanged: (
        ProtocolId,
        ConnectionMethodKind,
        List<ConnectionMethodKey>,
        Boolean,
    ) -> Unit,
    private val onHostChanged: (HostSettings) -> Unit,
    private val onAudioChanged: (ProjectionAudioSettings) -> Unit,
    private val onLocationChanged: (ProjectionLocationSettings) -> Unit,
    private val onPerformanceChanged: (ProjectionPerformanceSettings) -> Unit,
    private val onConnectionPreferencesChanged: (
        com.geekplay.projection.ConnectionMethodKey,
        ProjectionNetworkSettings,
    ) -> Unit,
    private val onProtocolSettingsChanged: (ProtocolSettingsChange<*>) -> Unit,
    private val commands: HostCommandCallbacks,
) {
    fun addConnectionControl(parent: LinearLayout) {
        addConnectionStatus(parent)
        addProtocols(parent)
        addSharedWireless(parent)
    }

    /** Current-session group; empty while the host is idle, so the group list hides it. */
    fun addConnectionStatus(parent: LinearLayout) {
        if (state().connection.phase == HostConnectionPhase.IDLE) return
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_current_connection)) {
                addConnectionStatusAndActions(this)
            },
        )
    }

    /** One group per registered protocol. */
    fun addProtocols(parent: LinearLayout) {
        connectionProtocolChoices().forEach { choice ->
            addProtocolConnectionSettings(parent = parent, choice = choice)
        }
    }

    /** Wireless resources shared by every wireless protocol. */
    fun addSharedWireless(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_shared_wireless),
                description = context.getString(
                    R.string.host_settings_shared_wireless_description,
                ),
            ) {
                addView(
                    controls.status(
                        title = context.getString(R.string.host_settings_hotspot_status),
                        value = state().hotspotSummary,
                        attention = state().manualHotspotError != null,
                    ).apply { tag = HostSettingsDynamicView.HOTSPOT_STATUS },
                )
                state().manualHotspotError?.let { error ->
                    addView(
                        controls.text(error, 13f, controls.palette.warning),
                        row(top = 8),
                    )
                }
            },
        )
    }

    private fun addConnectionStatusAndActions(parent: LinearLayout) {
        val connection = state().connection
        parent.addView(
            controls.status(
                title = selectedConnectionLabel(connection.activeMethod),
                value = connection.status.ifBlank {
                    context.getString(R.string.host_settings_no_active_session)
                },
                attention = connection.phase == HostConnectionPhase.FAILED,
            ).apply { tag = HostSettingsDynamicView.CONNECTION_STATUS },
        )
        connection.detail.takeIf(String::isNotBlank)?.let { detail ->
            parent.addView(
                controls.text(detail, 13f, controls.palette.secondaryText).apply {
                    tag = HostSettingsDynamicView.CONNECTION_DETAIL
                },
                row(top = 8),
            )
        }
        val actions = mutableListOf<View>()
        if (connection.returnToProjectionEnabled) {
            actions += controls.action(
                context.getString(R.string.host_settings_return_to_projection),
                primary = true,
            ) { commands.connection(HostConnectionCommand.ReturnToProjection) }
        }
        if (connection.disconnectEnabled) {
            actions += controls.action(
                context.getString(R.string.host_settings_disconnect),
                danger = true,
            ) { commands.connection(HostConnectionCommand.Disconnect) }
        }
        if (actions.isNotEmpty()) {
            parent.addView(
                controls.actionRow(actions),
                row(top = 14),
            )
        }
    }

    internal fun addProtocolConnectionSettings(
        parent: LinearLayout,
        choice: HostProtocolChoice,
    ) {
        val projection = state().draft.projection
        val methods = state().connection.capabilities
            .filter { it.protocol == choice.protocol }
            .distinctBy(HostConnectionCapability::methodKey)
        val usbMethods = methods.filter { it.kind == ConnectionMethodKind.USB }
        val wirelessMethods = methods.filter {
            it.kind == ConnectionMethodKind.WIRELESS
        }
        if (methods.isEmpty()) return
        parent.addBlock(
            controls.section(
                title = choice.displayName,
                description = context.getString(
                    R.string.host_settings_protocol_section_description,
                    choice.displayName,
                ),
            ) {
                addProtocolEnabledControl(
                    parent = this,
                    protocol = choice.protocol,
                    displayName = choice.displayName,
                )
                if (projection.isProtocolEnabled(choice.protocol)) {
                    if (usbMethods.isNotEmpty()) {
                        addView(
                            hostSettingsDivider(context, controls.palette.outline),
                            row(top = 14).apply { height = context.dp(1) },
                        )
                        addConnectionKindEnabledControl(
                            parent = this,
                            protocol = choice.protocol,
                            displayName = choice.displayName,
                            kind = ConnectionMethodKind.USB,
                            methods = usbMethods,
                        )
                    }
                    if (wirelessMethods.isNotEmpty()) {
                        addView(
                            hostSettingsDivider(context, controls.palette.outline),
                            row(top = 14).apply { height = context.dp(1) },
                        )
                        addConnectionKindEnabledControl(
                            parent = this,
                            protocol = choice.protocol,
                            displayName = choice.displayName,
                            kind = ConnectionMethodKind.WIRELESS,
                            methods = wirelessMethods,
                        )
                        if (
                            wirelessMethods.any {
                                projection.isMethodConfiguredEnabled(it.methodKey)
                            }
                        ) {
                            addWirelessNetworkControls(
                                parent = this,
                                protocol = choice.protocol,
                            )
                        }
                    }
                }
            }.apply { if (connectionSelectionLocked()) disableSettingControls() },
        )
    }

    private fun addProtocolEnabledControl(
        parent: LinearLayout,
        protocol: ProtocolId,
        displayName: String,
    ) {
        val projection = state().draft.projection
        parent.addView(
            controls.toggle(
                label = context.getString(
                    R.string.host_settings_protocol_enabled,
                    displayName,
                ),
                description = context.getString(
                    R.string.host_settings_protocol_enabled_description,
                ),
                checked = projection.isProtocolEnabled(protocol),
            ) { enabled ->
                if (!connectionSelectionLocked()) {
                    onProtocolEnabledChanged(protocol, enabled)
                }
            }.apply {
                isEnabled = !connectionSelectionLocked()
            },
        )
    }

    private fun addConnectionKindEnabledControl(
        parent: LinearLayout,
        protocol: ProtocolId,
        displayName: String,
        kind: ConnectionMethodKind,
        methods: List<HostConnectionCapability>,
    ) {
        val projection = state().draft.projection
        val isUsb = kind == ConnectionMethodKind.USB
        parent.addView(
            controls.toggle(
                label = context.getString(
                    if (isUsb) {
                        R.string.host_settings_protocol_wired_enabled
                    } else {
                        R.string.host_settings_protocol_wireless_enabled
                    },
                    displayName,
                ),
                description = context.getString(
                    if (isUsb) {
                        R.string.host_settings_protocol_wired_enabled_description
                    } else {
                        R.string.host_settings_protocol_wireless_enabled_description
                    },
                    displayName,
                ),
                checked = methods.any {
                    projection.isMethodConfiguredEnabled(it.methodKey)
                },
            ) { enabled ->
                if (!connectionSelectionLocked()) {
                    onConnectionKindEnabledChanged(
                        protocol,
                        kind,
                        methods.map(HostConnectionCapability::methodKey),
                        enabled,
                    )
                }
            }.apply { isEnabled = !connectionSelectionLocked() },
            row(top = 14),
        )
    }

    private fun connectionSelectionLocked(): Boolean {
        val connection = state().connection
        return connection.phase == HostConnectionPhase.CONNECTING ||
            connection.phase == HostConnectionPhase.CONNECTED ||
            connection.phase == HostConnectionPhase.STOPPING ||
            connection.disconnectEnabled
    }

    private fun View.disableSettingControls() {
        if (isClickable || isFocusable || this is android.widget.CompoundButton ||
            this is android.widget.SeekBar || this is android.widget.EditText || this is android.widget.Spinner
        ) {
            isEnabled = false
            alpha = 0.55f
        }
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).disableSettingControls()
        }
    }

    fun enforceTransientEditLock(root: View) {
        if (state().connection.phase !in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.STOPPING)) return
        // Status and its disconnect action remain usable while a connection is pending.
        fun visit(view: View) {
            if (view.id == R.id.host_settings_section &&
                view.findViewWithTag<View>(HostSettingsDynamicView.CONNECTION_STATUS) == null
            ) {
                view.disableSettingControls()
            } else if (view is ViewGroup) {
                for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
        }
        visit(root)
    }

    private fun wirelessSelection(protocol: ProtocolId): ConnectionMethodKey? {
        val projection = state().draft.projection
        val configured = projection.methodKeyOrNull(protocol)
        return configured
            ?.let(state().connection::capability)
            ?.takeIf { it.kind == ConnectionMethodKind.WIRELESS }
            ?.methodKey
            ?: state().connection.capabilities.firstOrNull {
                it.protocol == protocol &&
                    it.kind == ConnectionMethodKind.WIRELESS &&
                    it.available
            }?.methodKey
            ?: configured?.takeIf {
                state().connection.capability(it)?.kind == ConnectionMethodKind.WIRELESS
            }
    }

    private fun selectedConnectionLabel(
        method: ConnectionMethodKey?,
    ): String {
        if (method == null) {
            return context.getString(R.string.host_settings_status)
        }
        return state().connection.capability(method)
            ?.connectionDisplayName
            ?: context.getString(R.string.host_settings_status)
    }

    fun addAppearance(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_appearance),
                description = context.getString(R.string.host_settings_appearance_description),
            ) {
                addView(
                    controls.segmented(
                        label = context.getString(R.string.host_settings_appearance_mode),
                        options = listOf(
                            HostAppearance.AUTO to
                                context.getString(R.string.host_settings_appearance_auto),
                            HostAppearance.LIGHT to
                                context.getString(R.string.host_settings_appearance_light),
                            HostAppearance.DARK to
                                context.getString(R.string.host_settings_appearance_dark),
                        ),
                        selected = state().draft.host.appearance,
                    ) { appearance ->
                        onHostChanged(state().draft.host.copy(appearance = appearance))
                    },
                    row(top = 14),
                )
            },
        )
    }

    private fun addWirelessNetworkControls(
        parent: LinearLayout,
        protocol: ProtocolId,
    ) {
        val selectedMethod = wirelessSelection(protocol) ?: return
        val selectedCapability =
            state().connection.capability(selectedMethod) ?: return
        val selectableMethods = state().connection.capabilities.filter {
            it.protocol == protocol &&
                it.kind == ConnectionMethodKind.WIRELESS
        }
        if (selectedCapability.kind != ConnectionMethodKind.WIRELESS ||
            selectableMethods.isEmpty()
        ) {
            return
        }
        val declaredModes = selectableMethods.flatMap { it.networkModes }.toSet()
        if (declaredModes.isEmpty()) return
        val availableModes =
            state().availableHotspotModes.filter { it in declaredModes }
        if (availableModes.isEmpty()) return
        val network = state().draft.networkFor(
            selectedCapability.methodKey,
        )
        parent.addView(
            controls.choices(
                label = context.getString(R.string.host_settings_wifi_session),
                options = availableModes.map { mode ->
                    mode to context.getString(
                        when (mode) {
                            WirelessHotspotMode.WIFI_P2P ->
                                R.string.host_settings_wifi_p2p
                            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT ->
                                R.string.host_settings_local_only_hotspot
                            WirelessHotspotMode.MANUAL ->
                                R.string.host_settings_manual_hotspot
                        },
                    )
                },
                selected = network.wirelessHotspotMode,
                compact = true,
            ) { mode ->
                val draft = state().draft
                val network = draft.networkFor(selectedCapability.methodKey)
                    .copy(wirelessHotspotMode = mode)
                val method = selectableMethods.firstOrNull {
                    mode in it.networkModes
                }?.methodKey
                if (method == null) return@choices
                val updatedNetwork =
                    state().draft.networkFor(method)
                        .copy(wirelessHotspotMode = network.wirelessHotspotMode)
                onConnectionPreferencesChanged(
                    method,
                    updatedNetwork,
                )
            },
            row(top = 12),
        )
        if (network.wirelessHotspotMode == WirelessHotspotMode.MANUAL) {
            addManualHotspotFields(
                parent = parent,
                method = selectedCapability.methodKey,
            )
        }
    }

    fun addStartup(parent: LinearLayout) {
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_startup)) {
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_auto_start),
                        description = context.getString(
                            R.string.host_settings_auto_start_description,
                        ),
                        checked = state().draft.host.autoStartOnBoot,
                    ) { checked ->
                        onHostChanged(state().draft.host.copy(autoStartOnBoot = checked))
                    }.apply { tag = HostSettingsDynamicView.STARTUP_AUTO_START },
                )
            },
        )
    }

    fun addDriving(parent: LinearLayout) {
        addGestures(parent)
        addVehicleLighting(parent)
        addSteeringWheelControls(parent)
        addDrivingSide(parent)
    }

    /** Driving side group; owned by the active protocol because it is a negotiated contract. */
    fun addDrivingSide(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.DRIVING, parent)
    }

    /** Host-side gestures group. */
    fun addGestures(parent: LinearLayout) {
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_group_gestures)) {
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_more_gestures),
                        description = context.getString(
                            R.string.host_settings_more_gestures_description,
                        ),
                        checked = state().draft.host.moreGesturesToSettings,
                    ) { checked ->
                        onHostChanged(
                            state().draft.host.copy(moreGesturesToSettings = checked),
                        )
                    }.apply { tag = HostSettingsDynamicView.MORE_GESTURES },
                )
            },
        )
    }

    /** Vehicle lighting group; absent when the resolved head unit proves no lighting control. */
    fun addVehicleLighting(parent: LinearLayout) {
        if (!state().daytimeRunningLight.supported) return
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_vehicle_lighting)) {
                addView(
                    controls.toggle(
                        label = context.getString(
                            R.string.host_settings_daytime_running_lights,
                        ),
                        description = daytimeRunningLightDescription(),
                        checked = state().daytimeRunningLight.checked,
                    ) { enabled ->
                        commands.vehicle(HostVehicleCommand.SetDaytimeRunningLight(enabled))
                    }.apply {
                        tag = HostSettingsDynamicView.DAYTIME_RUNNING_LIGHT
                        bindDaytimeRunningLight(this as LinearLayout)
                    },
                )
            },
        )
    }

    fun addSteeringWheelControls(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_steering_wheel),
                description = context.getString(
                    R.string.host_settings_steering_wheel_description,
                ),
            ) {
                VehicleInputCommand.entries.forEachIndexed { index, command ->
                    val keys = state().draft.steeringWheel.keyMappings
                        .filterValues { it == command }
                        .keys
                        .sorted()
                    addView(
                        controls.status(
                            title = steeringWheelCommandLabel(command),
                            value =
                                if (state().steeringWheelLearningCommand == command) {
                                    context.getString(R.string.host_settings_steering_wheel_press_key)
                                } else if (keys.isEmpty()) {
                                    context.getString(R.string.host_settings_steering_wheel_unassigned)
                                } else {
                                    keys.joinToString { "Key $it" }
                                },
                            attention = state().steeringWheelLearningCommand == command,
                        ),
                        row(top = if (index == 0) 0 else 10),
                    )
                    addView(
                        controls.action(
                            context.getString(
                                if (state().steeringWheelLearningCommand == command) {
                                    R.string.host_settings_steering_wheel_cancel_learning
                                } else {
                                    R.string.host_settings_steering_wheel_learn
                                },
                            ),
                        ) {
                            commands.vehicle(
                                if (state().steeringWheelLearningCommand == command) {
                                    HostVehicleCommand.CancelSteeringWheelLearning
                                } else {
                                    HostVehicleCommand.LearnSteeringWheelCommand(command)
                                },
                            )
                        },
                        row(top = 6),
                    )
                }
                addView(
                    controls.action(
                        context.getString(R.string.host_settings_steering_wheel_reset),
                    ) {
                        commands.vehicle(HostVehicleCommand.ResetSteeringWheelMappings)
                    },
                    row(top = 12),
                )
            },
        )
    }

    private fun steeringWheelCommandLabel(command: VehicleInputCommand): String =
        context.getString(
            when (command) {
                VehicleInputCommand.MEDIA_PREVIOUS ->
                    R.string.host_settings_steering_wheel_previous
                VehicleInputCommand.MEDIA_NEXT ->
                    R.string.host_settings_steering_wheel_next
                VehicleInputCommand.MEDIA_PLAY_PAUSE ->
                    R.string.host_settings_steering_wheel_play_pause
                VehicleInputCommand.VOICE_ASSISTANT ->
                    R.string.host_settings_steering_wheel_voice
            },
        )

    fun refreshDaytimeRunningLight(root: View) {
        root.findViewWithTag<LinearLayout>(
            HostSettingsDynamicView.DAYTIME_RUNNING_LIGHT,
        )?.let(::bindDaytimeRunningLight)
    }

    fun refreshProductDraft(root: View) {
        bindToggle(
            root,
            HostSettingsDynamicView.STARTUP_AUTO_START,
            state().draft.host.autoStartOnBoot,
        ) { checked ->
            onHostChanged(state().draft.host.copy(autoStartOnBoot = checked))
        }
        bindToggle(
            root,
            HostSettingsDynamicView.MORE_GESTURES,
            state().draft.host.moreGesturesToSettings,
        ) { checked ->
            onHostChanged(state().draft.host.copy(moreGesturesToSettings = checked))
        }
        bindSlider(
            root,
            HostSettingsDynamicView.TARGET_FRAME_RATE,
            (
                ProjectionPerformanceSettings.MIN_TARGET_VIDEO_FRAME_RATE..
                    ProjectionPerformanceSettings.MAX_TARGET_VIDEO_FRAME_RATE
                step ProjectionPerformanceSettings.TARGET_VIDEO_FRAME_RATE_STEP
                ).toList(),
            state().draft.performance.targetVideoFrameRate,
        )
        bindToggle(
            root,
            HostSettingsDynamicView.HIDE_TOP_BAR,
            state().draft.host.hideTopBar,
        ) { checked ->
            onHostChanged(state().draft.host.copy(hideTopBar = checked))
        }
        bindToggle(
            root,
            HostSettingsDynamicView.HIDE_BOTTOM_BAR,
            state().draft.host.hideBottomBar,
        ) { checked ->
            onHostChanged(state().draft.host.copy(hideBottomBar = checked))
        }
        bindSlider(
            root,
            HostSettingsDynamicView.MAIN_AUDIO_BUFFER,
            (
                ProjectionPerformanceSettings.MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS..
                    ProjectionPerformanceSettings.MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS
                step ProjectionPerformanceSettings.MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS
                ).toList(),
            state().draft.performance.mainMediaAudioBufferDurationMs,
        )
        bindToggle(
            root,
            HostSettingsDynamicView.NAVIGATION_DUCKING,
            state().draft.audio.navigationAudioPolicy == NavigationAudioPolicy.DUCK,
        ) { checked ->
            onAudioChanged(
                state().draft.audio.copy(
                    navigationAudioPolicy =
                        if (checked) NavigationAudioPolicy.DUCK else NavigationAudioPolicy.MIX,
                ),
            )
        }
        bindToggle(
            root,
            HostSettingsDynamicView.MEDIA_METRICS,
            state().draft.host.mediaMetricsEnabled,
        ) { checked ->
            onHostChanged(state().draft.host.copy(mediaMetricsEnabled = checked))
        }
        bindToggle(
            root,
            HostSettingsDynamicView.DEBUG_LOGS,
            state().draft.host.debugLogsEnabled,
        ) { checked ->
            onHostChanged(state().draft.host.copy(debugLogsEnabled = checked))
        }
    }

    fun refreshMaintenance(root: View) {
        val diagnostics = state().headUnitDiagnostics
        root.findViewWithTag<TextView>(
            HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_STATUS,
        )?.text = diagnostics.status
        refreshDiagnosticRows(
            root = root,
            owner = HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_STATUS,
            rows = diagnostics.rows,
        )
        root.findViewWithTag<android.widget.Button>(
            HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_REFRESH,
        )?.apply {
            text = context.getString(
                if (diagnostics.loading) {
                    R.string.host_settings_head_unit_diagnostics_refreshing
                } else {
                    R.string.host_settings_head_unit_diagnostics_refresh
                },
            )
            isEnabled = !diagnostics.loading
        }

        val maintenance = state().projectionControllerMaintenance
        root.findViewWithTag<TextView>(
            HostSettingsDynamicView.PROJECTION_CONTROLLER_STATUS,
        )?.text = maintenance.status
        refreshDiagnosticRows(
            root = root,
            owner = HostSettingsDynamicView.PROJECTION_CONTROLLER_STATUS,
            rows = maintenance.rows,
        )
        root.findViewWithTag<android.widget.Button>(
            HostSettingsDynamicView.PROJECTION_CONTROLLER_REFRESH,
        )?.apply {
            text = context.getString(
                if (maintenance.loading) {
                    R.string.host_settings_projection_controller_refreshing
                } else {
                    R.string.host_settings_projection_controller_refresh
                },
            )
            isEnabled = !maintenance.loading
        }
        root.findViewWithTag<android.widget.Button>(
            HostSettingsDynamicView.PROJECTION_CONTROLLER_RESTORE,
        )?.isEnabled = !maintenance.loading
    }

    private fun refreshDiagnosticRows(
        root: View,
        owner: HostSettingsDynamicView,
        rows: List<HostDiagnosticRow>,
    ) {
        rows.forEachIndexed { index, row ->
            val container = root.findViewWithTag<LinearLayout>(
                HostSettingsDynamicDiagnosticRow(owner, index),
            ) ?: return@forEachIndexed
            (container.getChildAt(1) as? TextView)?.text = row.value
        }
    }

    private fun bindToggle(
        root: View,
        tag: HostSettingsDynamicView,
        checked: Boolean,
        onChanged: (Boolean) -> Unit,
    ) {
        val toggle = root.findViewWithTag<LinearLayout>(tag)
            ?.getChildAt(1) as? Switch ?: return
        toggle.setOnCheckedChangeListener(null)
        toggle.isChecked = checked
        toggle.setOnCheckedChangeListener { _, value -> onChanged(value) }
    }

    private fun bindSlider(
        root: View,
        tag: HostSettingsDynamicView,
        values: List<Int>,
        selected: Int,
    ) {
        val container = root.findViewWithTag<LinearLayout>(tag) ?: return
        val selectedIndex = values.indexOf(selected).takeIf { it >= 0 } ?: return
        val slider = container.getChildAt(1) as? HostSettingsSeekBar ?: return
        if (slider.progressBeforeTouch == null) slider.progress = selectedIndex
    }

    private fun bindDaytimeRunningLight(control: LinearLayout) {
        val uiState = state().daytimeRunningLight
        val copy = control.getChildAt(0) as? LinearLayout ?: return
        val description = copy.getChildAt(1) as? TextView ?: return
        val toggle = control.getChildAt(1) as? Switch ?: return
        description.apply {
            text = daytimeRunningLightDescription()
            minLines = 2
            maxLines = 2
        }
        toggle.setOnCheckedChangeListener(null)
        toggle.isChecked = uiState.checked
        toggle.isEnabled = uiState.enabled
        toggle.alpha = if (uiState.enabled) 1f else 0.5f
        control.alpha = if (uiState.enabled) 1f else 0.65f
        toggle.setOnCheckedChangeListener { _, enabled ->
            commands.vehicle(HostVehicleCommand.SetDaytimeRunningLight(enabled))
        }
    }

    private fun daytimeRunningLightDescription(): String =
        context.getString(
            when (state().daytimeRunningLight.status) {
                HostDaytimeRunningLightStatus.UNAVAILABLE,
                HostDaytimeRunningLightStatus.READ_FAILED,
                -> R.string.host_settings_daytime_running_lights_unavailable
                HostDaytimeRunningLightStatus.LOADING ->
                    R.string.host_settings_daytime_running_lights_loading
                HostDaytimeRunningLightStatus.READY ->
                    R.string.host_settings_daytime_running_lights_description
                HostDaytimeRunningLightStatus.POWER_STATE_UNAVAILABLE ->
                    R.string.host_settings_daytime_running_lights_power_unavailable
                HostDaytimeRunningLightStatus.POWER_STATE_NOT_READY ->
                    R.string.host_settings_daytime_running_lights_power_required
                HostDaytimeRunningLightStatus.UPDATING ->
                    R.string.host_settings_daytime_running_lights_updating
                HostDaytimeRunningLightStatus.COMMAND_REJECTED ->
                    R.string.host_settings_daytime_running_lights_write_rejected
                HostDaytimeRunningLightStatus.NOT_CONFIRMED ->
                    R.string.host_settings_daytime_running_lights_not_confirmed
            },
        )

    fun addLocation(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_location),
                description = context.getString(R.string.host_settings_location_description),
            ) {
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_location_reporting),
                        description = context.getString(
                            R.string.host_settings_location_reporting_description,
                        ),
                        checked = state().draft.location.reportingEnabled,
                    ) { enabled ->
                        onLocationChanged(
                            state().draft.location.copy(reportingEnabled = enabled),
                        )
                    }.apply {
                        tag = HostSettingsDynamicView.LOCATION_REPORTING
                        if (connectionSelectionLocked()) disableSettingControls()
                    },
                )
            },
        )
        addProtocolContribution(HostProtocolSettingsSection.LOCATION, parent)
    }

    fun addDisplay(parent: LinearLayout, includeAdvancedCodec: Boolean) {
        addProjectionQuality(parent)
        addFullscreen(parent)
        addProtocolDisplay(parent, includeAdvancedCodec)
        addSafeArea(parent)
    }

    internal fun addProtocolDisplay(parent: LinearLayout, includeAdvancedCodec: Boolean) {
        addProtocolContribution(
            HostProtocolSettingsSection.DISPLAY,
            parent,
            HostProtocolSettingsOptions(includeAdvancedCodec = includeAdvancedCodec),
        )
    }

    /** Host frame-rate group. */
    fun addProjectionQuality(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_display_geometry),
                description = context.getString(
                    R.string.host_settings_projection_performance_description,
                ),
            ) {
                addView(
                    controls.slider(
                        label = context.getString(R.string.host_settings_frame_rate),
                        values = (
                            ProjectionPerformanceSettings.MIN_TARGET_VIDEO_FRAME_RATE..
                                ProjectionPerformanceSettings.MAX_TARGET_VIDEO_FRAME_RATE
                            step ProjectionPerformanceSettings.TARGET_VIDEO_FRAME_RATE_STEP
                            ).toList(),
                        selected = state().draft.performance.targetVideoFrameRate,
                        valueLabel = { context.getString(R.string.host_settings_fps, it) },
                    ) { value ->
                        onPerformanceChanged(
                            state().draft.performance.copy(
                                targetVideoFrameRate = value,
                            ),
                        )
                    }.apply {
                        tag = HostSettingsDynamicView.TARGET_FRAME_RATE
                        if (connectionSelectionLocked()) disableSettingControls()
                    },
                )
            },
        )
    }

    /** Protocol-owned safe-area group. */
    fun addSafeArea(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.SAFE_AREA, parent)
    }

    fun addFullscreen(parent: LinearLayout) {
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_fullscreen)) {
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_hide_top_bar),
                        description = context.getString(
                            R.string.host_settings_hide_top_bar_description,
                        ),
                        checked = state().draft.host.hideTopBar,
                    ) { checked ->
                        onHostChanged(state().draft.host.copy(hideTopBar = checked))
                    }.apply {
                        tag = HostSettingsDynamicView.HIDE_TOP_BAR
                        if (connectionSelectionLocked()) disableSettingControls()
                    },
                )
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_hide_bottom_bar),
                        description = context.getString(
                            R.string.host_settings_hide_bottom_bar_description,
                        ),
                        checked = state().draft.host.hideBottomBar,
                    ) { checked ->
                        onHostChanged(state().draft.host.copy(hideBottomBar = checked))
                    }.apply {
                        tag = HostSettingsDynamicView.HIDE_BOTTOM_BAR
                        if (connectionSelectionLocked()) disableSettingControls()
                    },
                    row(top = 12),
                )
            },
        )
    }

    fun addAudio(parent: LinearLayout, includeAdvancedMapping: Boolean) {
        addAudioMixing(parent)
        addAudioOutput(parent, includeAdvancedMapping)
    }

    /** Host buffering and navigation mixing group. */
    fun addAudioMixing(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_audio),
                description = context.getString(R.string.host_settings_audio_description),
            ) {
                val performance = state().draft.performance
                val audio = state().draft.audio
                addView(
                    controls.slider(
                        label = context.getString(R.string.host_settings_audio_buffer),
                        values = (
                            ProjectionPerformanceSettings
                                .MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS..
                                ProjectionPerformanceSettings
                                    .MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS
                            step ProjectionPerformanceSettings
                                .MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS
                            ).toList(),
                        selected = performance.mainMediaAudioBufferDurationMs,
                        valueLabel = {
                            context.getString(R.string.host_settings_milliseconds, it)
                        },
                    ) { value ->
                        onPerformanceChanged(
                            state().draft.performance.copy(
                                mainMediaAudioBufferDurationMs = value,
                            ),
                        )
                    }.apply {
                        tag = HostSettingsDynamicView.MAIN_AUDIO_BUFFER
                        if (connectionSelectionLocked()) disableSettingControls()
                    },
                )
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_navigation_audio_duck),
                        description = context.getString(
                            R.string.host_settings_navigation_audio_duck_description,
                        ),
                        checked = audio.navigationAudioPolicy == NavigationAudioPolicy.DUCK,
                    ) { checked ->
                        onAudioChanged(
                            state().draft.audio.copy(
                                navigationAudioPolicy = if (checked) {
                                    NavigationAudioPolicy.DUCK
                                } else {
                                    NavigationAudioPolicy.MIX
                                },
                            ),
                        )
                    }.apply { tag = HostSettingsDynamicView.NAVIGATION_DUCKING },
                    row(top = 14),
                )
            },
        )
    }

    /** Protocol audio controls, with optional advanced mapping in single-workspace settings. */
    fun addAudioOutput(parent: LinearLayout, includeAdvancedMapping: Boolean) {
        addProtocolContribution(
            HostProtocolSettingsSection.AUDIO,
            parent,
            HostProtocolSettingsOptions(
                includeAdvancedAudioMapping = includeAdvancedMapping,
            ),
        )
    }

    internal fun addAudioChannelMapping(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.AUDIO_OUTPUT, parent)
    }

    fun addIdentity(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.IDENTITY, parent)
    }

    fun addDiagnostics(parent: LinearLayout) {
        addHeadUnitStatus(parent)
        addLocalTools(parent)
    }

    /** Read-only head-unit and projection-controller observations. */
    fun addHeadUnitStatus(parent: LinearLayout) {
        val diagnostics = state().headUnitDiagnostics
        if (diagnostics.supported) {
            parent.addBlock(
                controls.section(
                    title = context.getString(R.string.host_settings_head_unit_diagnostics),
                    description = context.getString(
                        R.string.host_settings_head_unit_diagnostics_description,
                    ),
                ) {
                    if (diagnostics.status.isNotBlank()) {
                        addView(
                            controls.text(
                                diagnostics.status,
                                13f,
                                controls.palette.secondaryText,
                            ).apply {
                                tag = HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_STATUS
                            },
                        )
                    }
                    diagnostics.rows.forEachIndexed { index, row ->
                        addView(
                            controls.status(row.label, row.value).apply {
                                tag = HostSettingsDynamicDiagnosticRow(
                                    HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_STATUS,
                                    index,
                                )
                            },
                            row(top = 12),
                        )
                    }
                    addView(
                        controls.action(
                            context.getString(
                                if (diagnostics.loading) {
                                    R.string.host_settings_head_unit_diagnostics_refreshing
                                } else {
                                    R.string.host_settings_head_unit_diagnostics_refresh
                                },
                            ),
                        ) {
                            commands.maintenance(HostMaintenanceCommand.RefreshHeadUnitDiagnostics)
                        }.apply {
                            tag = HostSettingsDynamicView.HEAD_UNIT_DIAGNOSTICS_REFRESH
                            isEnabled = !diagnostics.loading
                        },
                        row(top = 14),
                    )
                },
            )
        }
        val maintenance = state().projectionControllerMaintenance
        if (maintenance.supported) {
            parent.addBlock(
                controls.section(
                    title = context.getString(
                        R.string.host_settings_projection_controller_maintenance,
                    ),
                    description = context.getString(
                        R.string.host_settings_projection_controller_maintenance_description,
                    ),
                ) {
                    if (maintenance.status.isNotBlank()) {
                        addView(
                            controls.text(
                                maintenance.status,
                                13f,
                                controls.palette.secondaryText,
                            ).apply {
                                tag = HostSettingsDynamicView.PROJECTION_CONTROLLER_STATUS
                            },
                        )
                    }
                    maintenance.rows.forEachIndexed { index, row ->
                        addView(
                            controls.status(row.label, row.value).apply {
                                tag = HostSettingsDynamicDiagnosticRow(
                                    HostSettingsDynamicView.PROJECTION_CONTROLLER_STATUS,
                                    index,
                                )
                            },
                            row(top = 12),
                        )
                    }
                    addView(
                        controls.action(
                            context.getString(
                                if (maintenance.loading) {
                                    R.string.host_settings_projection_controller_refreshing
                                } else {
                                    R.string.host_settings_projection_controller_refresh
                                },
                            ),
                        ) {
                            commands.maintenance(HostMaintenanceCommand.RefreshProjectionControllerMaintenance,
                            )
                        }.apply {
                            tag = HostSettingsDynamicView.PROJECTION_CONTROLLER_REFRESH
                            isEnabled = !maintenance.loading
                        },
                        row(top = 14),
                    )
                    if (maintenance.canRepair) {
                        addView(
                            controls.action(
                                context.getString(
                                    R.string.host_settings_projection_controller_repair,
                                ),
                                danger = true,
                            ) {
                                commands.maintenance(
                                    HostMaintenanceCommand.RepairProjectionController,
                                )
                            },
                            row(top = 10),
                        )
                    }
                    if (maintenance.canRestoreOriginal) {
                        addView(
                            controls.action(
                                context.getString(
                                    R.string.host_settings_projection_controller_restore,
                                ),
                                danger = true,
                            ) {
                                commands.maintenance(HostMaintenanceCommand.RestoreOriginalProjectionController,
                                )
                            }.apply {
                                tag = HostSettingsDynamicView.PROJECTION_CONTROLLER_RESTORE
                                isEnabled = !maintenance.loading
                            },
                            row(top = 10),
                        )
                    }
                },
            )
        }
    }

    /** Local observation tools owned by the host. */
    fun addLocalTools(parent: LinearLayout) {
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_diagnostics),
                description = context.getString(R.string.host_settings_diagnostics_description),
            ) {
                val host = state().draft.host
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_media_metrics),
                        description = context.getString(
                            R.string.host_settings_media_metrics_description,
                        ),
                        checked = host.mediaMetricsEnabled,
                    ) { checked ->
                        onHostChanged(state().draft.host.copy(mediaMetricsEnabled = checked))
                    }.apply { tag = HostSettingsDynamicView.MEDIA_METRICS },
                )
                addView(
                    controls.toggle(
                        label = context.getString(R.string.host_settings_debug_logs),
                        description = context.getString(
                            R.string.host_settings_debug_logs_description,
                        ),
                        checked = host.debugLogsEnabled,
                    ) { checked ->
                        onHostChanged(state().draft.host.copy(debugLogsEnabled = checked))
                    }.apply { tag = HostSettingsDynamicView.DEBUG_LOGS },
                    row(top = 12),
                )
                addView(
                    controls.action(
                        context.getString(R.string.host_settings_open_bluetooth),
                    ) { commands.maintenance(HostMaintenanceCommand.OpenBluetoothSettings) },
                    row(top = 14),
                )
                if (state().canEnableMicrophone) {
                    addView(controls.action(context.getString(R.string.host_settings_enable_microphone)) {
                        commands.maintenance(HostMaintenanceCommand.EnableMicrophone)
                    }.apply { isEnabled = !connectionSelectionLocked() }, row(top = 10))
                }
                if (state().canEnableNotificationControls) {
                    addView(controls.action(context.getString(R.string.host_settings_enable_notification_controls)) {
                        commands.maintenance(HostMaintenanceCommand.EnableNotificationControls)
                    }.apply { isEnabled = !connectionSelectionLocked() }, row(top = 10))
                }
            },
        )
        addProtocolContribution(HostProtocolSettingsSection.DIAGNOSTICS, parent)
    }

    fun addLanguage(parent: LinearLayout) {
        @Suppress("DEPRECATION")
        val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.resources.configuration.locales[0]
        } else {
            context.resources.configuration.locale
        }
        parent.addBlock(
            controls.section(
                title = context.getString(R.string.host_settings_language),
                description = context.getString(
                    R.string.host_settings_language_description,
                    state().productIdentity.displayName,
                ),
            ) {
                addView(
                    controls.status(
                        title = context.getString(R.string.host_settings_current_language),
                        value = locale.displayName,
                    ),
                )
                addView(
                    controls.action(
                        context.getString(R.string.host_settings_open_app_settings),
                    ) { commands.maintenance(HostMaintenanceCommand.OpenApplicationSettings) },
                    row(top = 12),
                )
            },
        )
    }

    fun addAbout(parent: LinearLayout, includeExit: Boolean) {
        parent.addBlock(
            controls.section(
                title = state().productIdentity.displayName,
                description = context.getString(R.string.host_settings_about_tagline),
            ) {
                addView(
                    controls.status(
                        title = context.getString(R.string.host_settings_version),
                        value = state().appVersionName,
                    ),
                )
                addView(
                    controls.text(
                        context.getString(
                            R.string.host_settings_about_body,
                            state().productIdentity.displayName,
                        ),
                        14f,
                        controls.palette.secondaryText,
                    ),
                    row(top = 12),
                )
                addView(
                    controls.text(
                        context.getString(R.string.host_settings_acknowledgements),
                        15f,
                        controls.palette.primaryText,
                        bold = true,
                    ),
                    row(top = 16),
                )
                addView(
                    controls.text(
                        context.getString(
                            R.string.host_settings_acknowledgements_body,
                            state().productIdentity.displayName,
                        ),
                        13f,
                        controls.palette.secondaryText,
                    ),
                    row(top = 6),
                )
            },
        )
        if (includeExit) addExit(parent)
    }

    internal fun addExit(parent: LinearLayout) {
        if (exitPresent()) {
            parent.addBlock(
                controls.section(
                    title = context.getString(R.string.host_settings_exit_section),
                    description = context.getString(
                        R.string.host_settings_exit_description,
                        state().productIdentity.displayName,
                    ),
                ) {
                    addView(
                        controls.action(
                            context.getString(
                                R.string.host_settings_exit,
                                state().productIdentity.displayName,
                            ),
                            danger = true,
                        ) { commands.maintenance(HostMaintenanceCommand.ExitApplication) },
                    )
                },
            )
        }
    }

    fun addAdvanced(parent: LinearLayout) {
        addProtocolContribution(
            HostProtocolSettingsSection.ADVANCED,
            parent,
            HostProtocolSettingsOptions(
                includeAdvancedCodec = true,
                includeAdvancedAudioMapping = true,
            ),
        )
    }

    fun refreshProtocolDynamicContent(root: View) {
        val items = HostProtocolSettingsSection.entries
            .asSequence()
            .map { section -> protocolModel(section) }
            .flatMap { model -> model.groups.asSequence() }
            .flatMap { group -> group.items.asSequence() }
            .toList()
        items.filterIsInstance<HostProtocolSettingsItemModel.MicrophoneMeter>()
            .singleOrNull()
            ?.state
            ?.let { microphone ->
                root.findViewWithTag<LinearLayout>(HostSettingsDynamicView.MICROPHONE_METER)
                    ?.let { meter ->
                        val row = meter.getChildAt(0) as? LinearLayout ?: return@let
                        (row.getChildAt(0) as? TextView)?.apply {
                            text = microphone.status
                            setTextColor(
                                if (microphone.running) {
                                    controls.palette.success
                                } else {
                                    controls.palette.secondaryText
                                },
                            )
                        }
                        (row.getChildAt(1) as? TextView)?.text = context.getString(
                            R.string.host_settings_percent,
                            microphone.peakPercent,
                        )
                        (meter.getChildAt(1) as? android.widget.ProgressBar)?.progress =
                            microphone.peakPercent.coerceIn(0, 100)
                    }
            }
        items.filterIsInstance<HostProtocolSettingsItemModel.Status>()
            .filter { it.dynamicId != null }
            .forEach { status ->
                root.findViewWithTag<LinearLayout>(
                    HostProtocolDynamicView(status.dynamicId!!),
                )?.let { view ->
                    (view.getChildAt(1) as? TextView)?.apply {
                        text = status.value
                        setTextColor(
                            if (status.attention) {
                                controls.palette.warning
                            } else {
                                controls.palette.primaryText
                            },
                        )
                    }
                }
            }
    }

    // ---- group presence and copy, used by the three-pane group list ----

    internal fun connectionStatusPresent(): Boolean =
        state().connection.phase != HostConnectionPhase.IDLE

    internal fun sharedWirelessPresent(): Boolean =
        state().connection.registeredProtocolChoices.any { choice ->
            state().connection.capabilities.any {
                it.protocol == choice.protocol &&
                    it.kind == ConnectionMethodKind.WIRELESS
            }
        }

    internal fun drivingSidePresent(): Boolean =
        protocolSectionPresent(HostProtocolSettingsSection.DRIVING)

    internal fun protocolSectionPresent(section: HostProtocolSettingsSection): Boolean =
        protocolModel(section).groups.isNotEmpty()

    internal fun headUnitStatusPresent(): Boolean =
        state().headUnitDiagnostics.supported || state().projectionControllerMaintenance.supported

    internal fun exitPresent(): Boolean = state().canExitApplication

    internal fun vehicleLightingPresent(): Boolean =
        state().daytimeRunningLight.supported

    internal fun connectionProtocolChoices(): List<HostProtocolChoice> =
        state().connection.registeredProtocolChoices

    internal fun protocolGroupNote(protocol: ProtocolId): String {
        val projection = state().draft.projection
        if (!projection.isProtocolEnabled(protocol)) {
            return context.getString(R.string.host_settings_group_protocol_note_disabled)
        }
        val kinds = state().connection.capabilities
            .filter { it.protocol == protocol }
            .map(HostConnectionCapability::kind)
            .toSet()
        val wired = ConnectionMethodKind.USB in kinds
        val wireless = ConnectionMethodKind.WIRELESS in kinds
        return context.getString(
            when {
                wired && wireless ->
                    R.string.host_settings_group_protocol_note_wired_wireless
                wireless -> R.string.host_settings_group_protocol_note_wireless
                else -> R.string.host_settings_group_protocol_note_wired
            },
        )
    }

    private fun addProtocolContribution(
        section: HostProtocolSettingsSection,
        parent: LinearLayout,
        options: HostProtocolSettingsOptions = HostProtocolSettingsOptions(),
    ) {
        val model = protocolModel(section, options)
        renderProtocolSettingsScreen(parent, model)
    }

    private fun protocolModel(
        section: HostProtocolSettingsSection,
        options: HostProtocolSettingsOptions = HostProtocolSettingsOptions(),
    ): HostProtocolSettingsScreenModel {
        val screenState = state()
        val protocol = screenState.settingsProtocol
        val contribution =
            screenState.protocolSettingsContributions.find(protocol)
                ?: return HostProtocolSettingsScreenModel.EMPTY
        return contribution.build(
            section = section,
            environment = HostProtocolSettingsEnvironment(
                context = context,
                stateProvider = state,
                onProtocolSettingsChanged = onProtocolSettingsChanged,
                onCommand = commands.protocol,
                options = options,
            ),
        )
    }

    private fun renderProtocolSettingsScreen(
        parent: LinearLayout,
        model: HostProtocolSettingsScreenModel,
    ) {
        model.groups.forEach { group ->
            parent.addView(
                controls.section(group.title, group.description) {
                    group.items.forEach { item ->
                        addView(
                            renderProtocolSettingsItem(item),
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                topMargin = context.dp(item.topMarginDp)
                            },
                        )
                    }
                }.apply { if (connectionSelectionLocked()) disableSettingControls() },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = context.dp(group.topMarginDp)
                },
            )
        }
    }

    private fun renderProtocolSettingsItem(
        item: HostProtocolSettingsItemModel,
    ): View = when (item) {
        is HostProtocolSettingsItemModel.Toggle ->
            controls.toggle(
                label = item.label,
                description = item.description,
                checked = item.checked,
                onChanged = item.onChanged,
            )
        is HostProtocolSettingsItemModel.Segmented ->
            controls.segmented(
                label = item.label,
                options = item.options.indices.map { index ->
                    index to item.options[index].label
                },
                selected = item.selectedIndex,
                isEnabled = { index -> item.options[index].enabled },
                onSelected = item.onSelected,
            )
        is HostProtocolSettingsItemModel.Slider ->
            controls.slider(
                label = item.label,
                values = item.values,
                selected = item.selected,
                valueLabel = item.valueLabel,
                onChanged = item.onSelected,
            )
        is HostProtocolSettingsItemModel.Input ->
            controls.input(
                label = item.label,
                value = item.value,
                onChanged = item.onChanged,
            )
        is HostProtocolSettingsItemModel.Status ->
            controls.status(
                title = item.title,
                value = item.value,
                attention = item.attention,
            ).apply {
                item.dynamicId?.let { tag = HostProtocolDynamicView(it) }
            }
        is HostProtocolSettingsItemModel.Text ->
            controls.text(
                value = item.value,
                sizeSp = item.sizeSp,
                color = when (item.style) {
                    HostProtocolSettingsTextStyle.PRIMARY -> controls.palette.primaryText
                    HostProtocolSettingsTextStyle.SECONDARY -> controls.palette.secondaryText
                    HostProtocolSettingsTextStyle.WARNING -> controls.palette.warning
                },
                bold = item.bold,
            )
        is HostProtocolSettingsItemModel.Action ->
            renderProtocolSettingsAction(item.model)
        is HostProtocolSettingsItemModel.ActionGroup ->
            when (item.orientation) {
                HostProtocolSettingsActionOrientation.HORIZONTAL_EQUAL ->
                    controls.actionRow(item.actions.map(::renderProtocolSettingsAction))
                HostProtocolSettingsActionOrientation.VERTICAL ->
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        item.actions.forEachIndexed { index, action ->
                            addView(
                                renderProtocolSettingsAction(action),
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    context.dp(controls.metrics.actionHeightDp),
                                ).apply {
                                    if (index > 0) topMargin = context.dp(8)
                                },
                            )
                        }
                    }
            }
        is HostProtocolSettingsItemModel.MicrophoneMeter ->
            controls.microphoneMeter(item.state).apply {
                tag = HostSettingsDynamicView.MICROPHONE_METER
            }
        is HostProtocolSettingsItemModel.ArtworkEditor ->
            renderProtocolArtworkEditor(item)
    }

    private fun renderProtocolSettingsAction(
        model: HostProtocolSettingsActionModel,
    ): View =
        controls.action(
            label = model.label,
            primary = model.primary,
            danger = model.danger,
            onClick = model.onClick,
        ).apply {
            isEnabled = model.enabled
            alpha = if (isEnabled) 1f else 0.52f
        }

    private fun renderProtocolArtworkEditor(
        model: HostProtocolSettingsItemModel.ArtworkEditor,
    ): View {
        val icon = ImageView(context).apply {
            background = android.graphics.drawable.ColorDrawable(
                controls.palette.inactiveTrack,
            )
            val artwork = model.artworkBytes()
            val bitmap = artwork?.let {
                android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)
            }
            if (bitmap != null) {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bitmap)
            } else {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                context.hostProductLogoResource().takeIf { it != 0 }?.let(::setImageResource)
            }
        }
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            listOf(model.chooseAction, model.resetAction).forEachIndexed { index, action ->
                addView(
                    renderProtocolSettingsAction(
                        action.copy(enabled = action.enabled && model.editable),
                    ),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        context.dp(controls.metrics.actionHeightDp),
                    ).apply {
                        if (index > 0) topMargin = context.dp(8)
                    },
                )
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                icon,
                LinearLayout.LayoutParams(context.dp(76), context.dp(76)),
            )
            addView(
                actions,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginStart = context.dp(16) },
            )
        }
    }

    private fun addManualHotspotFields(
        parent: LinearLayout,
        method: ConnectionMethodKey,
    ) {
        val network = state().draft.networkFor(method)
        parent.addView(
            controls.input(
                label = context.getString(R.string.host_settings_hotspot_ssid),
                value = network.manualHotspotSsid,
                maxLength = 32,
            ) { value ->
                changeMethodNetwork(method) {
                    it.copy(manualHotspotSsid = value)
                }
            },
            row(top = 14),
        )
        parent.addView(
            controls.segmented(
                label = context.getString(R.string.host_settings_band),
                options = listOf(
                    ManualHotspotBand.AUTO to context.getString(R.string.host_settings_auto),
                    ManualHotspotBand.GHZ_2_4 to context.getString(
                        R.string.host_settings_2_4_ghz,
                    ),
                    ManualHotspotBand.GHZ_5 to context.getString(
                        R.string.host_settings_5_ghz,
                    ),
                ),
                selected = network.manualHotspotBand,
            ) { value ->
                changeMethodNetwork(method) {
                    it.copy(manualHotspotBand = value)
                }
            },
            row(top = 10),
        )
        parent.addView(
            controls.input(
                label = context.getString(R.string.host_settings_channel),
                value = network.manualHotspotChannel.toString(),
                numeric = true,
            ) { value ->
                changeMethodNetwork(method) {
                    it.copy(
                        manualHotspotChannel = value.toIntOrNull() ?: -1,
                    )
                }
            },
            row(top = 10),
        )
        parent.addView(
            controls.input(
                label = context.getString(R.string.host_settings_hotspot_password),
                value = network.manualHotspotPassphrase,
                maxLength = 63,
                password = true,
            ) { value ->
                changeMethodNetwork(method) {
                    it.copy(manualHotspotPassphrase = value)
                }
            },
            row(top = 10),
        )
        parent.addView(
            controls.choices(
                label = context.getString(R.string.host_settings_security),
                options = listOf(
                    ManualHotspotSecurity.OPEN to
                        context.getString(R.string.host_settings_security_open),
                    ManualHotspotSecurity.WPA2 to
                        context.getString(R.string.host_settings_security_wpa2),
                    ManualHotspotSecurity.WPA3_TRANSITION to
                        context.getString(R.string.host_settings_security_transition),
                    ManualHotspotSecurity.WPA3 to
                        context.getString(R.string.host_settings_security_wpa3),
                ),
                selected = network.manualHotspotSecurity,
            ) { value ->
                changeMethodNetwork(method) {
                    it.copy(manualHotspotSecurity = value)
                }
            },
            row(top = 10),
        )
    }

    private fun changeMethodNetwork(
        method: ConnectionMethodKey,
        transform: (ProjectionNetworkSettings) -> ProjectionNetworkSettings,
    ) {
        onConnectionPreferencesChanged(
            method,
            transform(state().draft.networkFor(method)),
        )
    }

    private fun LinearLayout.addBlock(view: View) {
        addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = context.dp(14) },
        )
    }

    private fun row(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = context.dp(top) }
}

private data class HostProtocolDynamicView(val id: String)
