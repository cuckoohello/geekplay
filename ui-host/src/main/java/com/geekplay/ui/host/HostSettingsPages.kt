package com.geekplay.ui.host

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.geekplay.configuration.HostAppearance
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.ManualHotspotBand
import com.geekplay.configuration.ManualHotspotSecurity
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionLocationSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionReturnMethod
import android.widget.Button
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.vehicle.audio.NavigationAudioPolicy
import com.geekplay.vehicle.input.VehicleInputCommand
import kotlin.math.roundToInt

enum class HostSettingsDynamicView {
    CONNECTION_STATUS,
    CONNECTION_DETAIL,
    HOTSPOT_STATUS,
    HOTSPOT_ERROR,
    STARTUP_AUTO_START,
    USAGE_STATISTICS,
    TARGET_FRAME_RATE,
    HIDE_TOP_BAR,
    HIDE_BOTTOM_BAR,
    MAIN_AUDIO_BUFFER,
    NAVIGATION_DUCKING,
    NAVIGATION_DUCKING_DESCRIPTION,
    NAVIGATION_MIXING_READBACK,
    AUDIO_DOWNMIX,
    HUD_ENABLED,
    MEDIA_METRICS,
    DEBUG_LOGS,
    MICROPHONE_METER,
    MICROPHONE_GAIN,
    MICROPHONE_TEST,
    DAYTIME_RUNNING_LIGHT,
    PROJECTION_CONTROLLER_STATUS,
    PROJECTION_CONTROLLER_REFRESH,
    PROJECTION_CONTROLLER_RESTORE,
    LOCATION_REPORTING,
    LOCATION_STATUS,
    LOCATION_COORDINATES,
    LOCATION_PROVIDER,
    LOCATION_ACCURACY,
    LOCATION_AGE,
    LOCATION_SHARING,
    STEERING_WHEEL_LEARNING,
    VOICE_KEY_TAKEOVER,
    RETURN_METHOD_DESCRIPTION,
    READ_ONLY_INFORMATION,
    EXIT_APPLICATION,
}

private data class HostSettingsDynamicDiagnosticRow(
    val owner: HostSettingsDynamicView,
    val index: Int,
)

private data class AutoConnectDeviceRows(val protocol: ProtocolId) {
    var devices: List<com.geekplay.configuration.WirelessAutoConnectDevice>? = null
    var activeAddress: String? = null
}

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
    private var licenseDialog: AlertDialog? = null
    private var audioChannelPicker: HostAudioChannelPicker? = null
    private var forgetDeviceDialog: android.app.AlertDialog? = null
    private data class AudioChannelValueTag(val role: com.geekplay.vehicle.audio.AudioOutputRole)
    private data class AudioFocusTag(val role: com.geekplay.vehicle.audio.AudioOutputRole)

    fun close() {
        forgetDeviceDialog?.dismiss()
        forgetDeviceDialog = null
        audioChannelPicker?.close()
        audioChannelPicker = null
        licenseDialog?.dismiss()
        licenseDialog = null
    }

    fun addConnectionControl(parent: LinearLayout) {
        addConnectionStatus(parent)
        addProtocols(parent)
        addSharedWireless(parent)
    }

    /** Current-session group; empty while the host is idle, so the group list hides it. */
    fun addConnectionStatus(parent: LinearLayout) {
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
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(controls.status(
                        title = context.getString(R.string.host_settings_hotspot_status),
                        value = state().hotspotSummary,
                        attention = state().manualHotspotError != null,
                    ).apply { tag = HostSettingsDynamicView.HOTSPOT_STATUS })
                    addView(controls.text(state().manualHotspotError.orEmpty(), 13f, controls.palette.warning).apply {
                        tag = HostSettingsDynamicView.HOTSPOT_ERROR
                        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
                    }, row(top = 8))
                })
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
                        addConnectionKindEnabledControl(
                            parent = this,
                            protocol = choice.protocol,
                            displayName = choice.displayName,
                            kind = ConnectionMethodKind.USB,
                            methods = usbMethods,
                        )
                    }
                    if (wirelessMethods.isNotEmpty()) {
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
        addProtocolContribution(
            section = HostProtocolSettingsSection.AUDIO_OUTPUT,
            parent = parent,
            protocol = choice.protocol,
        )
        if (choice.protocol in state().autoConnectDescriptions) {
            addAutoConnectDevices(parent, choice.protocol)
        }
    }

    private fun addAutoConnectDevices(parent: LinearLayout, protocol: ProtocolId) {
        parent.addView(controls.text(context.getString(R.string.host_settings_auto_devices),
            controls.metrics.sectionTitleSizeSp, controls.palette.primaryText, bold = true), row(top = 22))
        parent.addView(controls.text(state().autoConnectDescriptions.getValue(protocol),
            controls.metrics.noteSizeSp, controls.palette.secondaryText), row(top = 6))
        state().autoConnectHint?.let { hint ->
            parent.addView(controls.text(hint, controls.metrics.noteSizeSp, controls.palette.secondaryText), row(top = 6))
        }
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = AutoConnectDeviceRows(protocol)
        }
        parent.addView(rows, row(top = 12))
        refreshAutoConnectDevices(rows)
    }

    private fun refreshAutoConnectDevices(rows: LinearLayout) {
        val rendered = rows.tag as AutoConnectDeviceRows
        val current = state()
        val devices = current.autoConnectDevices.filter { it.method.protocol == rendered.protocol }
            .sortedBy { it.name.lowercase() }
        val active = current.activeAutoConnectDeviceAddress
            .takeIf { current.connection.activeMethod?.protocol == rendered.protocol }
        if (rendered.devices == devices && rendered.activeAddress == active) return
        rendered.devices = devices
        rendered.activeAddress = active
        rows.removeAllViews()
        if (devices.isEmpty()) {
            rows.addView(controls.text(context.getString(R.string.host_settings_auto_devices_empty),
                controls.metrics.titleSizeSp, controls.palette.primaryText), row(top = 18))
            rows.addView(controls.text(current.autoConnectEmptyDescriptions.getValue(rendered.protocol),
                controls.metrics.noteSizeSp, controls.palette.secondaryText), row(top = 8))
            return
        }
        devices.forEach { device ->
            val button = controls.action(context.getString(R.string.host_settings_auto_devices_forget)) {
                showForgetDevice(device, rows.rootView.systemUiVisibility)
            }.apply {
                contentDescription = context.getString(R.string.host_settings_auto_devices_forget_accessibility, device.name)
            }
            val label = if (device.bluetoothAddress == active) {
                context.getString(R.string.host_settings_auto_devices_current, device.name)
            } else device.name
            rows.addView(controls.settingRow(label, button,
                context.getString(R.string.host_settings_auto_devices_bluetooth, device.bluetoothAddress)))
            rows.addView(View(context).apply { setBackgroundColor(controls.palette.outline) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)))
        }
    }

    private fun showForgetDevice(device: com.geekplay.configuration.WirelessAutoConnectDevice, systemUiVisibility: Int) {
        forgetDeviceDialog?.dismiss()
        val dark = android.graphics.Color.red(controls.palette.background) +
            android.graphics.Color.green(controls.palette.background) + android.graphics.Color.blue(controls.palette.background) < 384
        val dialogContext = android.view.ContextThemeWrapper(context, if (dark) {
            android.R.style.Theme_Material_Dialog_Alert
        } else android.R.style.Theme_Material_Light_Dialog_Alert)
        forgetDeviceDialog = android.app.AlertDialog.Builder(dialogContext)
            .setTitle(context.getString(R.string.host_settings_auto_devices_forget_title, device.name))
            .setMessage(R.string.host_settings_auto_devices_forget_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.host_settings_auto_devices_forget_accessibility_short) { _, _ ->
                commands.settings(HostSettingsCommand.ForgetAutoConnectDevice(device.method.protocol, device.bluetoothAddress))
            }.create().apply {
                setOnShowListener {
                    findViewById<TextView>(android.R.id.message)?.apply {
                        textSize = controls.metrics.noteSizeSp
                        setTextColor(controls.palette.secondaryText)
                    }
                    val titleId = context.resources.getIdentifier("alertTitle", "id", "android")
                    findViewById<TextView>(titleId)?.apply {
                        textSize = controls.metrics.titleSizeSp
                        setTextColor(controls.palette.primaryText)
                    }
                    for (which in listOf(android.app.AlertDialog.BUTTON_NEGATIVE, android.app.AlertDialog.BUTTON_POSITIVE)) {
                        getButton(which).apply {
                            textSize = controls.metrics.noteSizeSp
                            isAllCaps = false
                            setTextColor(if (which == android.app.AlertDialog.BUTTON_POSITIVE) controls.palette.danger else controls.palette.primaryText)
                        }
                    }
                }
                // Keep the owner's immersive flags while the dialog acquires focus.
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                show()
                window?.decorView?.systemUiVisibility = systemUiVisibility
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            }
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
                label = context.getString(if (isUsb) R.string.host_settings_wired_label else R.string.host_settings_wireless_label),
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
            }.apply {
                isEnabled = !connectionSelectionLocked()
                val accessibleLabel = context.getString(if (isUsb) R.string.host_settings_protocol_wired_enabled else R.string.host_settings_protocol_wireless_enabled, displayName)
                contentDescription = accessibleLabel
                ((this as LinearLayout).getChildAt(1) as Switch).contentDescription = accessibleLabel
            },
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

    private fun View.disableSettingControls(sessionLocked: Boolean = true) {
        setTag(R.id.host_settings_session_edit_lock, sessionLocked)
        val input = this is android.widget.CompoundButton ||
            this is android.widget.SeekBar ||
            this is android.widget.EditText ||
            this is android.widget.Spinner ||
            this is Button
        if (input) {
            if (sessionLocked) lockSettingControl() else disableSettingControl()
        } else if (this is ViewGroup && sessionLocked && isClickable) {
            // Keep the row touchable so a tap can explain why the switch is locked.
            isFocusable = false
            alpha = 0.55f
            setOnTouchListener(lockFeedbackListener())
        }
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).disableSettingControls(sessionLocked)
        }
    }

    private fun View.lockSettingControl() {
        setTag(R.id.host_settings_session_edit_lock, true)
        disableSettingControl()
        if (this is HostSettingsSpinner) {
            onLockedTap = { showSessionLockedToast() }
        }
        if (getTag() != HostSettingsDynamicView.EXIT_APPLICATION) {
            (parent as? View)?.apply {
                isEnabled = true
                isFocusable = false
                setOnTouchListener(lockFeedbackListener())
            }
        }
    }

    private fun View.disableSettingControl() {
        if (this is HostSettingsSpinner) {
            onLockedTap = null
        }
        isEnabled = false
        isClickable = false
        alpha = 0.55f
    }

    private fun lockFeedbackListener(): View.OnTouchListener = View.OnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            showSessionLockedToast()
        }
        true
    }

    private fun showSessionLockedToast() {
        val display = context.resources.displayMetrics
        val widthDp = display.widthPixels / display.density
        val textSizeSp = (widthDp * 0.016f).coerceIn(16f, 20f)
        val horizontalPaddingDp = (textSizeSp * 1.3f).roundToInt().coerceAtLeast(20)
        val verticalPaddingDp = (textSizeSp * 0.8f).roundToInt().coerceAtLeast(12)
        val message = TextView(context).apply {
            text = context.getString(R.string.host_settings_session_locked_tap)
            setTextColor(Color.WHITE)
            textSize = textSizeSp
            gravity = Gravity.CENTER
            maxWidth = (display.widthPixels * 0.78f).roundToInt()
            setPadding(
                context.dp(horizontalPaddingDp),
                context.dp(verticalPaddingDp),
                context.dp(horizontalPaddingDp),
                context.dp(verticalPaddingDp),
            )
            background = hostRoundedBackground(context, 0xE62E332F.toInt(), 10)
        }
        @Suppress("DEPRECATION")
        Toast(context).apply {
            view = message
            duration = Toast.LENGTH_SHORT
            setGravity(Gravity.CENTER, 0, 0)
        }.show()
    }

    fun enforceTransientEditLock(root: View) {
        if (state().connection.phase !in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.STOPPING)) return
        // Status and its disconnect action remain usable while a connection is pending.
        fun visit(view: View) {
            if (view.id == R.id.host_settings_section &&
                view.findViewWithTag<View>(HostSettingsDynamicView.CONNECTION_STATUS) == null &&
                view.findViewWithTag<View>(HostSettingsDynamicView.PROJECTION_CONTROLLER_REFRESH) == null &&
                view.findViewWithTag<View>(HostSettingsDynamicView.READ_ONLY_INFORMATION) == null &&
                view.findViewWithTag<View>(HOST_UPDATE_SETTINGS_TAG) == null &&
                !(state().connection.phase == HostConnectionPhase.CONNECTING && view.findViewWithTag<View>(HostSettingsDynamicView.EXIT_APPLICATION) != null)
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
            controls.dropdown(
                label = context.getString(R.string.host_settings_wifi_session),
                options = availableModes.map { mode ->
                    mode to context.getString(
                        when (mode) {
                            WirelessHotspotMode.WIFI_P2P ->
                                R.string.host_settings_wifi_p2p
                            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT ->
                                R.string.host_settings_local_only_hotspot
                            WirelessHotspotMode.HEAD_UNIT_HOTSPOT ->
                                if (state().headUnitHotspotNeedsCredentials) R.string.host_settings_manual_hotspot
                                else R.string.host_settings_system_hotspot
                        },
                    )
                },
                selected = network.wirelessHotspotMode,
            ) { mode ->
                val draft = state().draft
                val network = draft.networkFor(selectedCapability.methodKey)
                    .copy(wirelessHotspotMode = mode)
                val method = selectableMethods.firstOrNull {
                    mode in it.networkModes
                }?.methodKey
                if (method == null) return@dropdown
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
        if (state().headUnitHotspotNeedsCredentials && network.wirelessHotspotMode == WirelessHotspotMode.HEAD_UNIT_HOTSPOT) {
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

    fun hudPresent(): Boolean = state().hudSupported

    fun addHud(parent: LinearLayout) {
        parent.addBlock(controls.section(context.getString(R.string.host_settings_hud)) {
            addView(controls.toggle(
                label = context.getString(R.string.host_settings_hud),
                description = context.getString(R.string.host_settings_hud_description),
                checked = state().draft.host.hudEnabled,
            ) { enabled -> onHostChanged(state().draft.host.copy(hudEnabled = enabled)) }
                .apply {
                    tag = HostSettingsDynamicView.HUD_ENABLED
                    if (connectionSelectionLocked()) disableSettingControls()
                })
        })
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
                    controls.segmented(
                        label = context.getString(R.string.host_settings_return_method),
                        options = listOf(
                            ProjectionReturnMethod.THREE_FINGER_SWIPE to
                                context.getString(R.string.host_settings_return_three_finger),
                            ProjectionReturnMethod.SCREEN_BUTTON to
                                context.getString(R.string.host_settings_return_button),
                        ),
                        selected = state().draft.host.returnMethod,
                    ) { method ->
                        onHostChanged(
                            state().draft.host.copy(returnMethod = method),
                        )
                    },
                )
                addView(controls.text(
                    returnMethodDescription(),
                    controls.metrics.noteSizeSp,
                    controls.palette.secondaryText,
                ).apply { tag = HostSettingsDynamicView.RETURN_METHOD_DESCRIPTION })
                addView(controls.text(
                    context.getString(R.string.host_settings_return_method_description),
                    controls.metrics.noteSizeSp,
                    controls.palette.secondaryText,
                ))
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
        parent.addBlock(controls.section(context.getString(R.string.host_settings_steering_wheel)) {
            addView(controls.toggle(
                label = context.getString(R.string.host_settings_voice_key_takeover),
                description = context.getString(R.string.host_settings_voice_key_takeover_description),
                checked = state().draft.host.voiceKeyTakeoverEnabled,
            ) { onHostChanged(state().draft.host.copy(voiceKeyTakeoverEnabled = it)) }
                .apply { tag = HostSettingsDynamicView.VOICE_KEY_TAKEOVER })
            addView(controls.settingRow(
                context.getString(R.string.host_settings_ordinary_keys),
                controls.action(context.getString(R.string.host_settings_restore_default)) {
                    commands.vehicle(HostVehicleCommand.ResetSteeringWheelMappings)
                },
            ).apply {
                minimumHeight = context.dp(controls.metrics.slimRowHeightDp)
                val inset = context.dp((8 * controls.metrics.scale).toInt().coerceAtLeast(4))
                setPadding(0, inset, 0, inset)
            })
            VehicleInputCommand.entries.forEach { command ->
                val keys = state().draft.steeringWheel.keyMappings.filterValues { it == command }.keys.sorted()
                val learning = state().steeringWheelLearningCommand == command
                val value = when {
                    learning -> context.getString(R.string.host_settings_steering_wheel_press_key)
                    keys.isEmpty() -> context.getString(R.string.host_settings_steering_wheel_unassigned)
                    else -> keys.joinToString { "Key $it" }
                }
                val action = controls.action(context.getString(if (learning) {
                    R.string.host_settings_steering_wheel_cancel_learning
                } else R.string.host_settings_steering_wheel_learn)) {
                    commands.vehicle(if (learning) HostVehicleCommand.CancelSteeringWheelLearning
                        else HostVehicleCommand.LearnSteeringWheelCommand(command))
                }
                addView(controls.valueActionRow(steeringWheelCommandLabel(command),
                    controls.text(value, controls.metrics.noteSizeSp, controls.palette.secondaryText), action).apply {
                    minimumHeight = context.dp(controls.metrics.slimRowHeightDp)
                    val inset = context.dp((8 * controls.metrics.scale).toInt().coerceAtLeast(4))
                    setPadding(0, inset, 0, inset)
                })
            }
            addView(controls.text(context.getString(R.string.host_settings_private_keys_note), controls.metrics.noteSizeSp, controls.palette.secondaryText))
        })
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
        root.findViewWithTag<TextView>(HostSettingsDynamicView.HOTSPOT_ERROR)?.apply {
            text = state().manualHotspotError.orEmpty()
            visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        }
        bindSlider(root, HostSettingsDynamicView.MICROPHONE_GAIN,
            (ProjectionAudioSettings.MIN_MICROPHONE_GAIN_PERCENT..ProjectionAudioSettings.MAX_MICROPHONE_GAIN_PERCENT).toList(),
            state().draft.audio.microphoneGainPercent)
        root.findViewWithTag<HostAppUpdateSettingsView>(HOST_UPDATE_SETTINGS_TAG)?.render(state())
        licenseDialog?.window?.decorView?.let { dialogRoot ->
            bindToggle(dialogRoot, HostSettingsDynamicView.USAGE_STATISTICS, state().draft.host.usageStatisticsEnabled, ::setUsageStatistics)
        }
        locationValues().forEach { (tag, value) ->
            root.findViewWithTag<LinearLayout>(tag)?.let { row ->
                (row.getChildAt(1) as? TextView)?.text = value
                if (tag == HostSettingsDynamicView.LOCATION_COORDINATES) {
                    ((row.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? TextView)?.text = coordinatesTitle()
                }
            }
        }
        com.geekplay.vehicle.audio.AudioOutputRole.entries.forEach { role ->
            root.findViewWithTag<TextView>(AudioChannelValueTag(role))?.text = audioChannelText(role)
            if (role != com.geekplay.vehicle.audio.AudioOutputRole.MEDIA) {
                bindToggle(root, AudioFocusTag(role), state().draft.audio.outputs.requestsFocus(role)) { enabled ->
                    onAudioChanged(state().draft.audio.copy(outputs = state().draft.audio.outputs.withFocus(role, enabled)))
                }
            }
        }
        audioChannelPicker?.refresh(state())
        root.findViewWithTag<TextView>(HostSettingsDynamicView.RETURN_METHOD_DESCRIPTION)?.text = returnMethodDescription()
        bindToggle(root, HostSettingsDynamicView.HUD_ENABLED, state().draft.host.hudEnabled) { enabled ->
            onHostChanged(state().draft.host.copy(hudEnabled = enabled))
        }
        bindToggle(
            root,
            HostSettingsDynamicView.STARTUP_AUTO_START,
            state().draft.host.autoStartOnBoot,
        ) { checked ->
            onHostChanged(state().draft.host.copy(autoStartOnBoot = checked))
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
        root.findViewWithTag<HostSettingsSegmented<NavigationAudioPolicy>>(
            HostSettingsDynamicView.NAVIGATION_DUCKING,
        )?.updateSelection(displayedNavigationAudioPolicy())
        root.findViewWithTag<TextView>(HostSettingsDynamicView.NAVIGATION_DUCKING_DESCRIPTION)?.text =
            navigationDuckingDescription()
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
        bindToggle(
            root,
            HostSettingsDynamicView.VOICE_KEY_TAKEOVER,
            state().draft.host.voiceKeyTakeoverEnabled,
        ) { checked ->
            onHostChanged(state().draft.host.copy(voiceKeyTakeoverEnabled = checked))
        }
    }

    fun refreshMaintenance(root: View) {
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
        tag: Any,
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
        when (val control = container.getChildAt(1)) {
            is HostSettingsSpinner -> control.updateSelection(selectedIndex)
            is HostSettingsSeekBar -> if (control.progressBeforeTouch == null) control.progress = selectedIndex
        }
    }

    private fun displayedNavigationAudioPolicy(): NavigationAudioPolicy {
        val selected = state().draft.audio.navigationAudioPolicy
        return if (selected == NavigationAudioPolicy.HARDWARE &&
            !state().navigationHardwareDuckingSupported
        ) {
            NavigationAudioPolicy.SOFTWARE
        } else {
            selected
        }
    }

    private fun navigationDuckingDescription(): String = context.getString(
        when (displayedNavigationAudioPolicy()) {
            NavigationAudioPolicy.MIX ->
                R.string.host_settings_navigation_ducking_mix_description
            NavigationAudioPolicy.SOFTWARE ->
                R.string.host_settings_navigation_ducking_software_description
            NavigationAudioPolicy.HARDWARE ->
                R.string.host_settings_navigation_ducking_hardware_description
        },
    )

    private fun navigationMixingReadbackText(): String {
        val mode = displayedNavigationAudioPolicy()
        val readback = state().navigationMixingReadback?.policy
        return when {
            readback == null ->
                context.getString(R.string.host_settings_navigation_readback_unknown)
            mode == NavigationAudioPolicy.SOFTWARE && readback == NavigationAudioPolicy.HARDWARE ->
                context.getString(R.string.host_settings_navigation_readback_software_hardware_on)
            mode == NavigationAudioPolicy.SOFTWARE ->
                context.getString(R.string.host_settings_navigation_readback_software)
            readback == NavigationAudioPolicy.HARDWARE ->
                context.getString(R.string.host_settings_navigation_readback_hardware_on)
            else ->
                context.getString(R.string.host_settings_navigation_readback_hardware_off)
        }
    }

    private fun returnMethodDescription(): String = context.getString(
        when (state().draft.host.returnMethod) {
            ProjectionReturnMethod.SCREEN_BUTTON -> R.string.host_settings_return_button_description
            ProjectionReturnMethod.THREE_FINGER_SWIPE -> R.string.host_settings_return_swipe_description
        },
    )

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
                locationValues().forEach { (tag, value) ->
                    val label = when (tag) {
                        HostSettingsDynamicView.LOCATION_STATUS -> R.string.host_location_status
                        HostSettingsDynamicView.LOCATION_PROVIDER -> R.string.host_location_provider
                        HostSettingsDynamicView.LOCATION_ACCURACY -> R.string.host_location_accuracy
                        HostSettingsDynamicView.LOCATION_AGE -> R.string.host_location_age
                        else -> R.string.host_location_sharing
                    }
                    val statusRow = if (tag == HostSettingsDynamicView.LOCATION_COORDINATES) {
                        controls.status(coordinatesTitle(), value)
                    } else controls.status(context.getString(label), value)
                    addView(statusRow.apply {
                        this.tag = tag
                        minimumHeight = context.dp(controls.metrics.slimRowHeightDp)
                    })
                }
            },
        )
        addProtocolContribution(HostProtocolSettingsSection.LOCATION, parent)
    }

    private fun locationValues(): List<Pair<HostSettingsDynamicView, String>> {
        val location = state().location
        return buildList {
            add(HostSettingsDynamicView.LOCATION_STATUS to context.getString(when (location.status) {
                HostLocationStatus.DISABLED -> R.string.host_location_disabled
                HostLocationStatus.PERMISSION_REQUIRED -> R.string.host_location_permission
                HostLocationStatus.LOCATION_DISABLED -> R.string.host_location_system_disabled
                HostLocationStatus.UNAVAILABLE -> R.string.host_location_unavailable
                HostLocationStatus.SEARCHING -> R.string.host_location_searching
                HostLocationStatus.LOCATED -> R.string.host_location_located
                HostLocationStatus.STALE -> R.string.host_location_stale
            }))
            add(HostSettingsDynamicView.LOCATION_COORDINATES to coordinatesText())
            add(HostSettingsDynamicView.LOCATION_PROVIDER to when (location.provider) {
                HostLocationProvider.GPS -> "GPS"
                HostLocationProvider.NETWORK -> context.getString(R.string.host_location_network)
                HostLocationProvider.FUSED -> context.getString(R.string.host_location_fused)
                HostLocationProvider.UNKNOWN -> "-"
            })
            add(HostSettingsDynamicView.LOCATION_ACCURACY to (location.accuracyMeters?.let {
                context.getString(R.string.host_location_meters, it)
            } ?: "-"))
            add(HostSettingsDynamicView.LOCATION_AGE to (location.ageSeconds?.let {
                context.getString(R.string.host_location_seconds, it)
            } ?: "-"))
            if (location.sharingSupported) add(HostSettingsDynamicView.LOCATION_SHARING to context.getString(when (location.sharing) {
                HostLocationSharingStatus.DISABLED -> R.string.host_location_disabled
                HostLocationSharingStatus.NOT_CONNECTED -> R.string.host_location_not_connected
                HostLocationSharingStatus.WAITING_FOR_PHONE -> R.string.host_location_waiting_phone
                HostLocationSharingStatus.WAITING_FOR_FIX -> R.string.host_location_waiting_data
                HostLocationSharingStatus.PROVIDING -> R.string.host_location_providing
            }))
        }
    }

    private fun coordinatesTitle(): String = context.getString(
        if (state().location.status == HostLocationStatus.STALE) R.string.host_location_previous_coordinates
        else R.string.host_location_current_coordinates,
    )

    private fun coordinatesText(): String {
        val latitude = state().location.latitudeDegrees ?: return context.getString(R.string.host_location_no_coordinates)
        val longitude = state().location.longitudeDegrees ?: return context.getString(R.string.host_location_no_coordinates)
        return context.getString(R.string.host_location_coordinates_value,
            kotlin.math.abs(latitude), if (latitude < 0) "S" else "N",
            kotlin.math.abs(longitude), if (longitude < 0) "W" else "E")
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

    internal fun addProtocolLayout(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.DISPLAY_LAYOUT, parent)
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
                    controls.dropdown(
                        label = context.getString(R.string.host_settings_frame_rate),
                        options = (
                            ProjectionPerformanceSettings.MIN_TARGET_VIDEO_FRAME_RATE..
                                ProjectionPerformanceSettings.MAX_TARGET_VIDEO_FRAME_RATE
                            step ProjectionPerformanceSettings.TARGET_VIDEO_FRAME_RATE_STEP
                            ).map { it to context.getString(R.string.host_settings_fps, it) },
                        selected = state().draft.performance.targetVideoFrameRate,
                        description = context.getString(R.string.host_settings_next_connection),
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
                    controls.dropdown(
                        label = context.getString(R.string.host_settings_audio_buffer),
                        options = (
                            ProjectionPerformanceSettings
                                .MIN_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS..
                                ProjectionPerformanceSettings
                                    .MAX_MAIN_MEDIA_AUDIO_BUFFER_DURATION_MS
                            step ProjectionPerformanceSettings
                                .MAIN_MEDIA_AUDIO_BUFFER_DURATION_STEP_MS
                            ).map { it to context.getString(R.string.host_settings_milliseconds, it) },
                        selected = performance.mainMediaAudioBufferDurationMs,
                        description = context.getString(R.string.host_settings_audio_buffer_note),
                    ) { value ->
                        onPerformanceChanged(
                            state().draft.performance.copy(
                                mainMediaAudioBufferDurationMs = value,
                            ),
                        )
                    }.apply {
                        tag = HostSettingsDynamicView.MAIN_AUDIO_BUFFER
                        if (connectionSelectionLocked() || !state().protocolUiState.usesHostAudioOutput) disableSettingControls(connectionSelectionLocked())
                    },
                )
                addView(
                    controls.segmented(
                        label = context.getString(R.string.host_settings_navigation_audio_duck),
                        options = buildList {
                            add(
                                NavigationAudioPolicy.MIX to
                                    context.getString(R.string.host_settings_navigation_ducking_mix),
                            )
                            add(
                                NavigationAudioPolicy.SOFTWARE to
                                    context.getString(R.string.host_settings_navigation_ducking_software),
                            )
                            if (state().navigationHardwareDuckingSupported) {
                                add(
                                    NavigationAudioPolicy.HARDWARE to
                                        context.getString(R.string.host_settings_navigation_ducking_hardware),
                                )
                            }
                        },
                        selected = displayedNavigationAudioPolicy(),
                        tag = HostSettingsDynamicView.NAVIGATION_DUCKING,
                    ) { policy ->
                        onAudioChanged(
                            state().draft.audio.copy(
                                navigationAudioPolicy = policy,
                            ),
                        )
                    }.apply {
                        if (!state().protocolUiState.usesHostAudioOutput) disableSettingControls(false)
                    },
                    row(top = 14),
                )
                addView(
                    controls.text(
                        navigationDuckingDescription(),
                        controls.metrics.noteSizeSp,
                        controls.palette.secondaryText,
                    ).apply {
                        tag = HostSettingsDynamicView.NAVIGATION_DUCKING_DESCRIPTION
                    },
                )
                if (!state().protocolUiState.usesHostAudioOutput) {
                    addView(controls.text(context.getString(R.string.host_settings_host_audio_unused), controls.metrics.noteSizeSp, controls.palette.secondaryText))
                } else if (state().navigationMixingReadback != null) {
                    addView(controls.text(navigationMixingReadbackText(), controls.metrics.noteSizeSp, controls.palette.secondaryText).apply {
                        tag = HostSettingsDynamicView.NAVIGATION_MIXING_READBACK
                    })
                }
            },
        )
    }

    private fun audioChannelText(role: com.geekplay.vehicle.audio.AudioOutputRole): String =
        state().draft.audio.outputs[role]?.let {
            context.getString(R.string.host_audio_channel_value, it)
        } ?: context.getString(R.string.host_audio_channel_system_default)

    fun addAudioChannels(parent: LinearLayout) {
        if (!state().protocolUiState.usesHostAudioOutput) {
            parent.addBlock(controls.section(context.getString(R.string.host_audio_channels)) {
                addView(controls.text(
                    context.getString(R.string.host_settings_audio_channels_unused),
                    controls.metrics.noteSizeSp,
                    controls.palette.secondaryText,
                ))
            })
            return
        }
        parent.addBlock(controls.section(context.getString(R.string.host_audio_channels)) {
            addView(controls.text(context.getString(R.string.host_audio_channels_description), controls.metrics.noteSizeSp, controls.palette.secondaryText))
            com.geekplay.vehicle.audio.AudioOutputRole.entries.forEach { role ->
                val value = controls.text(audioChannelText(role), controls.metrics.noteSizeSp, controls.palette.secondaryText).apply {
                    tag = AudioChannelValueTag(role)
                }
                val action = controls.action(context.getString(R.string.host_audio_channel_choose)) {
                    audioChannelPicker?.close()
                    audioChannelPicker = HostAudioChannelPicker(context, controls, role, commands.settings).also { it.show(state()) }
                }.apply {
                    contentDescription = context.getString(R.string.host_audio_channel_role_choose, role.label(context))
                }
                addView(controls.valueActionRow(role.label(context), value, action).apply {
                    if (connectionSelectionLocked()) disableSettingControls()
                })
                if (role != com.geekplay.vehicle.audio.AudioOutputRole.MEDIA) {
                    addView(controls.toggle(
                        context.getString(R.string.host_audio_focus_role, role.label(context)),
                        context.getString(if (role == com.geekplay.vehicle.audio.AudioOutputRole.NAVIGATION) R.string.host_audio_focus_navigation_note else R.string.host_audio_focus_speech_note),
                        state().draft.audio.outputs.requestsFocus(role),
                    ) { enabled ->
                        onAudioChanged(state().draft.audio.copy(outputs = state().draft.audio.outputs.withFocus(role, enabled)))
                    }.apply { tag = AudioFocusTag(role) })
                }
            }
            addView(
                controls.toggle(
                    context.getString(R.string.host_audio_downmix),
                    context.getString(R.string.host_audio_downmix_note),
                    state().draft.audio.outputs.downmixToMono,
                ) { enabled ->
                    onAudioChanged(
                        state().draft.audio.copy(
                            outputs = state().draft.audio.outputs.copy(downmixToMono = enabled),
                        ),
                    )
                }.apply {
                    tag = HostSettingsDynamicView.AUDIO_DOWNMIX
                    if (connectionSelectionLocked()) disableSettingControls()
                },
            )
            addView(controls.text(context.getString(R.string.host_audio_focus_duck_dependency), controls.metrics.noteSizeSp, controls.palette.secondaryText))
        })
    }

    internal fun hostMicrophonePresent(): Boolean = state().protocolUiState.usesHostAudioOutput

    /** Shared capture controls; each protocol applies the gain to its own uplink. */
    fun addAudioOutput(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.AUDIO, parent)
        if (hostMicrophonePresent()) addSharedMicrophone(parent)
    }

    private fun addSharedMicrophone(parent: LinearLayout) {
        parent.addBlock(controls.section(context.getString(R.string.host_settings_group_microphone)) {
            addView(controls.slider(
                label = context.getString(R.string.host_settings_microphone_gain),
                values = (ProjectionAudioSettings.MIN_MICROPHONE_GAIN_PERCENT..ProjectionAudioSettings.MAX_MICROPHONE_GAIN_PERCENT).toList(),
                selected = state().draft.audio.microphoneGainPercent,
                valueLabel = { context.getString(R.string.host_settings_percent, it) },
            ) { gain -> onAudioChanged(state().draft.audio.copy(microphoneGainPercent = gain)) }.apply {
                tag = HostSettingsDynamicView.MICROPHONE_GAIN
                if (connectionSelectionLocked()) disableSettingControls()
            })
            addView(controls.text(context.getString(R.string.host_settings_next_connection), controls.metrics.noteSizeSp, controls.palette.secondaryText))
            addView(controls.action(context.getString(if (state().microphone.running) R.string.host_settings_microphone_stop else R.string.host_settings_microphone_test)) {
                commands.settings(HostSettingsCommand.ToggleMicrophoneTest)
            }.apply {
                tag = HostSettingsDynamicView.MICROPHONE_TEST
                isEnabled = state().microphone.enabled || state().microphone.running
            }, row(top = 12))
            addView(controls.microphoneMeter(state().microphone).apply { tag = HostSettingsDynamicView.MICROPHONE_METER }, row(top = 10))
            if (state().canEnableMicrophone) {
                addView(
                    controls.settingRow(
                        context.getString(R.string.host_settings_enable_microphone),
                        controls.action(context.getString(R.string.host_settings_enable)) {
                            commands.maintenance(HostMaintenanceCommand.EnableMicrophone)
                        }.apply { if (connectionSelectionLocked()) lockSettingControl() },
                        context.getString(R.string.host_settings_enable_microphone_description),
                    ),
                    row(top = 10),
                )
            }
        })
    }

    internal fun canEnableNotificationControls(): Boolean =
        state().canEnableNotificationControls

    fun addPermissionActions(parent: LinearLayout) {
        if (!state().canEnableNotificationControls) return
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_projection_permissions)) {
                addView(
                    controls.settingRow(
                        context.getString(R.string.host_settings_enable_notification_controls),
                        controls.action(context.getString(R.string.host_settings_enable)) {
                            commands.maintenance(HostMaintenanceCommand.EnableNotificationControls)
                        }.apply { if (connectionSelectionLocked()) lockSettingControl() },
                        context.getString(R.string.host_settings_enable_notification_controls_description),
                    ),
                )
            },
        )
    }

    fun addIdentity(parent: LinearLayout) {
        addProtocolContribution(HostProtocolSettingsSection.IDENTITY, parent)
    }

    fun addDiagnostics(parent: LinearLayout) {
        addHeadUnitStatus(parent)
        addLocalTools(parent)
    }

    /** Projection-controller inspection and maintenance. */
    fun addHeadUnitStatus(parent: LinearLayout) {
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
                                controls.metrics.noteSizeSp,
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
            },
        )
        parent.addBlock(
            controls.section(context.getString(R.string.host_settings_diagnostics_tools)) {
                addView(
                    controls.settingRow(
                        context.getString(R.string.host_check_title),
                        controls.action(context.getString(R.string.host_check_action)) {
                            commands.maintenance(HostMaintenanceCommand.OpenHeadUnitCheck)
                        }.apply { tag = HostSettingsDynamicView.READ_ONLY_INFORMATION },
                        context.getString(R.string.host_check_settings_description),
                    ),
                )
                addView(
                    controls.settingRow(
                        context.getString(R.string.host_check_export),
                        controls.action(context.getString(R.string.host_settings_export)) {
                            commands.maintenance(HostMaintenanceCommand.ExportSessionLog)
                        }.apply { tag = HostSettingsDynamicView.READ_ONLY_INFORMATION },
                        context.getString(R.string.host_check_export_settings_description),
                    ),
                )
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
                addView(controls.settingRow(
                    context.getString(R.string.host_settings_open_app_settings),
                    controls.action(context.getString(R.string.host_settings_open)) {
                        commands.maintenance(HostMaintenanceCommand.OpenLanguageSettings)
                    },
                ))
            },
        )
    }

    fun addSoftwareUpdate(parent: LinearLayout) {
        parent.addBlock(controls.section(context.getString(R.string.host_update_title)) {
            addView(HostAppUpdateSettingsView(context, controls, commands).apply { render(state()) })
        })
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
                        controls.metrics.noteSizeSp,
                        controls.palette.secondaryText,
                    ),
                    row(top = 12),
                )
                addView(controls.settingRow(
                    label = context.getString(R.string.host_settings_acknowledgements),
                    control = controls.action(context.getString(R.string.host_settings_view), onClick = ::showLicenseDialog).apply {
                        tag = HostSettingsDynamicView.READ_ONLY_INFORMATION
                        contentDescription = context.getString(R.string.host_settings_acknowledgements_view)
                    },
                ))
                val feedbackAddress = context.getString(R.string.host_feedback_email)
                addView(controls.settingRow(
                    label = context.getString(R.string.host_settings_feedback_contact),
                    description = feedbackAddress,
                    control = controls.action(
                        context.getString(R.string.host_settings_feedback_copy),
                        onClick = { copyFeedbackAddress(feedbackAddress) },
                    ),
                ))
            },
        )
        if (includeExit) addExit(parent)
    }

    /** Head units usually have no mail client, so the address is copied instead of opened. */
    private fun copyFeedbackAddress(address: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        clipboard?.setPrimaryClip(
            android.content.ClipData.newPlainText(
                context.getString(R.string.host_settings_feedback_contact),
                address,
            ),
        )
        // Android 13 and later shows its own copy confirmation.
        if (Build.VERSION.SDK_INT < 33) {
            android.widget.Toast.makeText(
                context,
                context.getString(R.string.host_settings_feedback_copied),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun showLicenseDialog() {
        licenseDialog?.dismiss()
        val background = controls.palette.background
        val dark = Color.red(background) + Color.green(background) + Color.blue(background) < 384
        val dialogContext = ContextThemeWrapper(context, if (dark) {
            android.R.style.Theme_Material_Dialog_Alert
        } else android.R.style.Theme_Material_Light_Dialog_Alert)
        val content = LinearLayout(dialogContext).apply {
            orientation = LinearLayout.VERTICAL
            val inset = context.dp(24)
            setPadding(inset, context.dp(12), inset, 0)
            addView(controls.text(
                context.getString(R.string.host_settings_acknowledgements_body, state().productIdentity.displayName),
                controls.metrics.noteSizeSp,
                controls.palette.primaryText,
            ), row())
            addView(controls.toggle(
                label = context.getString(R.string.host_settings_usage_statistics),
                description = context.getString(R.string.host_settings_usage_statistics_note),
                checked = state().draft.host.usageStatisticsEnabled,
                onChanged = ::setUsageStatistics,
            ).apply { tag = HostSettingsDynamicView.USAGE_STATISTICS }, row(top = 12))
        }
        val dialog = AlertDialog.Builder(dialogContext)
            .setTitle(R.string.host_settings_acknowledgements)
            .setView(ScrollView(dialogContext).apply { addView(content) })
            .setPositiveButton(R.string.host_settings_dismiss, null)
            .create()
        licenseDialog = dialog
        dialog.setOnDismissListener { if (licenseDialog === dialog) licenseDialog = null }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(controls.palette.accent)
    }

    private fun setUsageStatistics(enabled: Boolean) {
        commands.settings(HostSettingsCommand.SetUsageStatisticsEnabled(enabled))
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
                    val exit = controls.action(context.getString(R.string.host_settings_action_exit), danger = true) {
                        commands.maintenance(HostMaintenanceCommand.ExitApplication)
                    }.apply {
                        tag = HostSettingsDynamicView.EXIT_APPLICATION
                        contentDescription = context.getString(R.string.host_settings_exit, state().productIdentity.displayName)
                    }
                    addView(controls.settingRow(
                        label = context.getString(R.string.host_settings_exit_action_title),
                        control = exit,
                        description = context.getString(R.string.host_settings_exit_action_note),
                    ))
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
        root.findViewWithTag<Button>(HostSettingsDynamicView.MICROPHONE_TEST)?.apply {
            text = context.getString(if (state().microphone.running) R.string.host_settings_microphone_stop else R.string.host_settings_microphone_test)
            isEnabled = state().microphone.enabled || state().microphone.running
        }
        state().autoConnectDescriptions.keys.forEach { protocol ->
            root.findViewWithTag<LinearLayout>(AutoConnectDeviceRows(protocol))?.let(::refreshAutoConnectDevices)
        }
        root.findViewWithTag<TextView>(HostSettingsDynamicView.NAVIGATION_MIXING_READBACK)?.text =
            navigationMixingReadbackText()
        val items = HostProtocolSettingsSection.entries
            .asSequence()
            .map { section -> protocolModel(section) }
            .flatMap { model -> model.groups.asSequence() }
            .flatMap { group -> group.items.asSequence() }
            .toList()
        state().microphone.let { microphone ->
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

    internal fun protocolSectionTitle(section: HostProtocolSettingsSection): String? =
        protocolModel(section).groups.firstOrNull()?.title

    internal fun headUnitStatusPresent(): Boolean =
        state().projectionControllerMaintenance.supported

    internal fun exitPresent(): Boolean = state().canExitApplication

    internal fun vehicleLightingPresent(): Boolean =
        state().daytimeRunningLight.supported

    internal fun connectionProtocolChoices(): List<HostProtocolChoice> =
        state().connection.registeredProtocolChoices

    internal fun selectedProtocolDisplayName(): String? =
        connectionProtocolChoices().firstOrNull { it.protocol == state().settingsProtocol }?.displayName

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

    private fun addProtocolContribution(
        section: HostProtocolSettingsSection,
        parent: LinearLayout,
        protocol: ProtocolId,
        options: HostProtocolSettingsOptions = HostProtocolSettingsOptions(),
    ) {
        renderProtocolSettingsScreen(parent, protocolModel(section, protocol, options))
    }

    private fun protocolModel(
        section: HostProtocolSettingsSection,
        options: HostProtocolSettingsOptions = HostProtocolSettingsOptions(),
    ): HostProtocolSettingsScreenModel =
        protocolModel(section, state().settingsProtocol, options)

    private fun protocolModel(
        section: HostProtocolSettingsSection,
        protocol: ProtocolId,
        options: HostProtocolSettingsOptions = HostProtocolSettingsOptions(),
    ): HostProtocolSettingsScreenModel {
        val contribution =
            state().protocolSettingsContributions.find(protocol)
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
        is HostProtocolSettingsItemModel.Dropdown ->
            controls.dropdown(
                label = item.label,
                options = item.options.mapIndexed { index, label -> index to label },
                selected = item.selectedIndex,
                onSelected = item.onSelected,
                description = item.description,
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
                sizeSp = maxOf(item.sizeSp, controls.metrics.noteSizeSp),
                color = when (item.style) {
                    HostProtocolSettingsTextStyle.PRIMARY -> controls.palette.primaryText
                    HostProtocolSettingsTextStyle.SECONDARY -> controls.palette.secondaryText
                    HostProtocolSettingsTextStyle.WARNING -> controls.palette.warning
                },
                bold = item.bold,
            )
        is HostProtocolSettingsItemModel.Action ->
            if (item.model.buttonLabel != null) {
                controls.settingRow(item.model.label, renderProtocolSettingsAction(item.model), item.model.description)
            } else renderProtocolSettingsAction(item.model)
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
            label = model.buttonLabel ?: model.label,
            primary = model.primary,
            danger = model.danger,
            onClick = model.onClick,
        ).apply {
            contentDescription = model.label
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
            orientation = LinearLayout.HORIZONTAL
            listOf(model.chooseAction, model.resetAction).forEachIndexed { index, action ->
                addView(
                    renderProtocolSettingsAction(
                        action.copy(enabled = action.enabled && model.editable),
                    ),
                    LinearLayout.LayoutParams(
                        0,
                        context.dp(controls.metrics.actionHeightDp),
                        1f,
                    ).apply {
                        if (index > 0) marginStart = context.dp(8)
                    },
                )
            }
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                icon,
                LinearLayout.LayoutParams(context.dp((84 * controls.metrics.scale).toInt()), context.dp((84 * controls.metrics.scale).toInt())),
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
        return controls.settingRow(model.label, content, controlWidthDp = (500 * controls.metrics.scale).toInt())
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
