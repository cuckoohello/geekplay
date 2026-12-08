package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import kotlin.math.roundToInt

class HostConnectionHomeUi(
    private val context: Context,
    productDisplayName: String,
    private val palette: HostSettingsPalette,
    private val onOpenSettings: () -> Unit,
    private val onRetryConnection: () -> Unit,
    private val onConnectionCommand: (HostConnectionCommand) -> Unit,
    private val onSetupAction: (HostConnectionSetupAction) -> Unit = {},
    private val onOpenSoftwareUpdates: () -> Unit = onOpenSettings,
    private val onOpenHeadUnitCheck: (() -> Unit)? = null,
) : HostWaitingUi {
    override val view = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            updateLayout(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        setBackgroundColor(palette.background)
        isClickable = true
    }
    private val content = column()
    private val toolbar = column()
    private val toolbarRow = FrameLayout(context)
    private val brandRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val logo = hostProductLogo(context, productDisplayName)
    private val brand = text(productDisplayName, bold = true).apply { isSingleLine = true }
    private val settingsButton = CenteredImageButton(context).apply {
        setImageResource(R.drawable.ic_host_settings)
        scaleType = ImageView.ScaleType.CENTER
        imageTintList = ColorStateList.valueOf(palette.primaryText)
        contentDescription = context.getString(R.string.host_ui_open_connection_settings)
        background = hostSettingsStateBackground(context, Color.TRANSPARENT, palette.surfaceElevated, Color.TRANSPARENT, 12)
        setOnClickListener { openSettingsOrUpdate() }
    }
    private val updateBadge = View(context).apply {
        background = hostRoundedBackground(context, palette.accent, 4)
        visibility = View.GONE
        tag = HOST_APP_UPDATE_BADGE_TAG
    }
    private val settingsIcon = FrameLayout(context).apply {
        addView(settingsButton, FrameLayout.LayoutParams(-1, -1))
        addView(updateBadge, FrameLayout.LayoutParams(context.dp(8), context.dp(8), Gravity.TOP or Gravity.END).apply {
            topMargin = context.dp(4)
            marginEnd = context.dp(4)
        })
    }
    private val updateButton = text(context.getString(R.string.host_update_home_available)).apply {
        isSingleLine = true
        gravity = Gravity.CENTER
        setTextColor(palette.accent)
        setPadding(context.dp(8), 0, context.dp(8), 0)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.host_update_view)
        setOnClickListener { onOpenSoftwareUpdates() }
        visibility = View.GONE
        tag = HOST_APP_UPDATE_TAG
    }
    private val toolbarActions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val diagnosticsLabel = context.getString(R.string.host_check_view_diagnostics)
    private val diagnosticsEntry = text(diagnosticsLabel).apply {
        isSingleLine = true
        gravity = Gravity.CENTER
        setPadding(context.dp(8), 0, context.dp(8), 0)
        isFocusable = true
        visibility = View.GONE
        setOnClickListener { onOpenHeadUnitCheck?.invoke() }
    }
    private val diagnosticsIcon = CenteredImageButton(context).apply {
        setImageResource(android.R.drawable.ic_menu_info_details)
        scaleType = ImageView.ScaleType.CENTER
        imageTintList = ColorStateList.valueOf(palette.primaryText)
        contentDescription = diagnosticsLabel
        visibility = View.GONE
        setOnClickListener { onOpenHeadUnitCheck?.invoke() }
    }
    private val protocolHost = FrameLayout(context).apply { tag = HOST_PROTOCOL_SELECTOR_TAG }
    private val protocolRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
        background = hostRoundedBackground(context, palette.surfaceElevated, 10)
    }
    private val protocolDropdown = hostProtocolDropdown(context, palette)
    private val workspace = FrameLayout(context)
    private val paths = LinearLayout(context)
    private val wirelessPath = column().apply { tag = HOST_WIRELESS_PATH_CARD_TAG }
    private val usbPath = column().apply { tag = HOST_WIRED_PATH_CARD_TAG }
    private val divider = View(context).apply { setBackgroundColor(palette.inactiveTrack) }
    private val wirelessHeader = pathHeader(R.drawable.ic_connection_wireless, R.string.host_ui_wireless_connection)
    private val usbHeader = pathHeader(R.drawable.ic_connection_usb, R.string.host_ui_wired_connection)
    private val phoneCaption = text(context.getString(R.string.host_ui_paired_phone), secondary = true)
    private val wirelessTitle = text("", bold = true)
    private val wirelessHelp = text("", secondary = true)
    private val usbCaption = text("", secondary = true)
    private val usbTitle = text(context.getString(R.string.host_ui_wired_ready), bold = true)
    private val usbHelp = text("", secondary = true)
    private val usbHint = text(context.getString(R.string.host_ui_usb_start_hint), secondary = true).apply { isSingleLine = true }
    private val candidateHost = column()
    private val wirelessCopy = centeredCopy(phoneCaption, wirelessTitle, wirelessHelp)
    private val usbCopy = centeredCopy(usbCaption, usbTitle, usbHelp)
    private val wirelessActions = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
    private val idleButtons = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private val usbActions = FrameLayout(context)
    private val session = column().apply { tag = HOST_CONNECTION_SESSION_TAG }
    private val sessionIdentity = text("", secondary = true)
    private val sessionTitle = text("", bold = true)
    private val sessionHelp = text("", secondary = true).apply { minLines = 2 }
    private val repairChip = text("", secondary = true).apply {
        visibility = View.GONE
        typeface = android.graphics.Typeface.MONOSPACE
        textSize = 12f
    }
    private val stageHost = FrameLayout(context).apply { minimumHeight = context.dp(32) }
    private val displayProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(palette.accent)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    private val sessionCopy = centeredCopy(sessionIdentity, sessionTitle, sessionHelp, repairChip).apply {
        addView(stageHost, matchWidth(top = 18))
        addView(displayProgress, LinearLayout.LayoutParams(context.dp(88), context.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = context.dp(16)
        })
    }
    private val sessionActions = LinearLayout(context).apply { gravity = Gravity.CENTER }
    private val primaryButton = actionButton(primary = true) { performPrimaryAction() }
    private val failureDiagnostics = actionButton(primary = false) { onOpenHeadUnitCheck?.invoke() }.apply {
        text = diagnosticsLabel
        visibility = View.GONE
    }
    private val continueAfterSetup = actionButton(primary = false) { onRetryConnection() }.apply {
        text = context.getString(R.string.host_ui_hotspot_continue)
        contentDescription = text
        visibility = View.GONE
    }
    private val pairButton = actionButton(primary = true) {
        latestModel?.takeIf {
            it.selectionEnabled && it.primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES &&
                latestState?.connection?.phase == HostConnectionPhase.IDLE
        }?.setupAction?.let(onSetupAction)
    }.apply {
        text = context.getString(R.string.host_ui_pair_phone)
        contentDescription = text
    }
    private val disconnectButton = actionButton(primary = false) {
        onConnectionCommand(HostConnectionCommand.Disconnect)
    }.apply {
        text = context.getString(R.string.host_settings_disconnect)
        contentDescription = text
    }
    private var latestState: HostUiState? = null
    private var stoppingAttempt = false
    private var reservePrimaryActionOnStop = false
    private var latestModel: HostConnectionHomeModel? = null
    private var layoutKey = ""
    private var compactUpdate = false
    private var sideBySide = false
    private var landscape = false
    private var actionWidth = context.dp(180)
    private var sessionActionWidth = actionWidth
    private var workspaceWidth = 0
    private var actionHeight = context.dp(48)
    private var stageWidth = context.dp(640)
    private var pathActionWidth = 0
    private var stageLabelSize = 14f
    private var externalStageMaxWidth = Int.MAX_VALUE
    private var renderedStep: HostConnectionStep? = null
    private var renderedRepair: HostRepairProgressUiState? = null
    private var renderedAttention = false
    private var protocolDropdownBinding: ProtocolDropdownBinding? = null
    private var protocolDropdownWidth = 0

    private data class ProtocolDropdownBinding(
        val choices: List<HostProtocolChoice>,
        val protocol: ProtocolId,
        val enabled: Boolean,
    )

    init {
        brandRow.addView(logo, LinearLayout.LayoutParams(context.dp(36), context.dp(36)))
        brandRow.addView(brand, matchWrap().apply { marginStart = context.dp(12) })
        toolbarRow.addView(brandRow, FrameLayout.LayoutParams(-2, -1, Gravity.START or Gravity.CENTER_VERTICAL))
        toolbarActions.addView(updateButton, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = context.dp(12) })
        toolbarActions.addView(diagnosticsEntry, LinearLayout.LayoutParams(-2, -1))
        toolbarActions.addView(diagnosticsIcon, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        toolbarActions.addView(settingsIcon, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        toolbarRow.addView(toolbarActions, FrameLayout.LayoutParams(-2, -1, Gravity.END or Gravity.CENTER_VERTICAL))
        protocolHost.addView(protocolRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        protocolHost.addView(protocolDropdown, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        toolbarRow.addView(protocolHost, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        toolbar.addView(toolbarRow, matchWidth())
        content.addView(toolbar, matchWidth())
        content.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))
        workspace.addView(paths, matchParent())
        workspace.addView(session, matchParent())
        wirelessPath.addView(wirelessHeader, matchWidth())
        wirelessPath.addView(copyViewport(wirelessCopy), LinearLayout.LayoutParams(-1, 0, 1f))
        wirelessPath.addView(wirelessActions, matchWidth())
        usbPath.addView(usbHeader, matchWidth())
        usbPath.addView(copyViewport(usbCopy), LinearLayout.LayoutParams(-1, 0, 1f))
        usbPath.addView(usbActions, matchWidth())
        usbActions.addView(usbHint, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        session.addView(copyViewport(sessionCopy), LinearLayout.LayoutParams(-1, 0, 1f))
        // Actions never share a scrolling/fixed-height card with status text.
        session.addView(sessionActions, matchWidth(top = 16))
        wirelessActions.addView(candidateHost, matchWidth())
        wirelessActions.addView(idleButtons, matchWidth())
        idleButtons.addView(pairButton, buttonLayout())
        idleButtons.addView(primaryButton, buttonLayout())
        sessionActions.addView(failureDiagnostics, buttonLayout())
        sessionActions.addView(continueAfterSetup, buttonLayout())
        sessionActions.addView(disconnectButton, buttonLayout())
        view.addView(content, matchParent())
        updateLayout(context.resources.displayMetrics.widthPixels, context.resources.displayMetrics.heightPixels)
    }

    override fun render(state: HostUiState) {
        val phase = state.connection.phase
        val displayRecovery = state.connection.displayRecovery
        val stopping = phase == HostConnectionPhase.STOPPING
        val previousPhase = latestState?.connection?.phase
        if (!stopping || previousPhase != HostConnectionPhase.STOPPING) {
            stoppingAttempt = stopping && previousPhase == HostConnectionPhase.CONNECTING
            reservePrimaryActionOnStop = stopping &&
                primaryButton.parent === sessionActions && primaryButton.visibility == View.VISIBLE
        }
        latestState = state
        val model = HostConnectionHomeResolver.resolve(state, context.getString(R.string.host_ui_usb_charge_only_description))
        latestModel = model
        val idle = state.connection.phase == HostConnectionPhase.IDLE
        val hasUpdate = idle && state.appUpdate.hasUpdate
        val pendingSetup = state.connection.requiredSetupAction.takeIf { phase == HostConnectionPhase.CONNECTING }
        val showToolbarDiagnostics = displayRecovery == null && when (phase) {
            HostConnectionPhase.CONNECTED -> state.connectionStatusOpen
            HostConnectionPhase.FAILED -> state.connection.disconnectEnabled
            else -> false
        }
        toolbar.visibility = visible(displayRecovery == null)
        displayProgress.visibility = visible(displayRecovery != null && displayRecovery != HostDisplayRecoveryStage.FAILED)
        continueAfterSetup.visibility = visible(pendingSetup?.requiresConfirmation == true)
        failureDiagnostics.visibility = visible(onOpenHeadUnitCheck != null && phase == HostConnectionPhase.FAILED && !showToolbarDiagnostics)
        updateButton.text = context.getString(if (state.appUpdate.status in setOf(
            HostAppUpdateStatus.READY_TO_INSTALL, HostAppUpdateStatus.INSTALL_PERMISSION_REQUIRED,
        )) R.string.host_update_home_pending_install else R.string.host_update_home_available)
        paths.visibility = visible(idle && model != null)
        session.visibility = visible(!idle || model == null)
        bindProtocols(model, idle, hasUpdate, showToolbarDiagnostics)
        if (model == null) {
            val allOff = state.projection.selectedMethodByProtocol.keys.none(state.projection::isProtocolEnabled)
            sessionIdentity.text = ""
            sessionIdentity.contentDescription = null
            sessionTitle.text = if (allOff) context.getString(R.string.host_ui_projection_disabled) else state.connection.status
            sessionTitle.setTextColor(palette.primaryText)
            sessionHelp.text = if (allOff) context.getString(R.string.host_ui_projection_disabled_help) else ""
            primaryButton.visibility = View.GONE
            pairButton.visibility = View.GONE
            disconnectButton.visibility = View.GONE
            sessionActions.visibility = View.GONE
            repairChip.visibility = View.GONE
            renderStages(null, false)
            return
        }
        sessionActions.visibility = View.VISIBLE
        val phone = model.candidates.firstOrNull { it.id == model.selectedCandidateId }?.name
            ?.takeIf(String::isNotBlank)
        val onlyUsb = state.connection.capabilities.none {
            it.protocol == model.protocol && it.kind == ConnectionMethodKind.WIRELESS &&
                state.projection.isMethodEnabled(it.methodKey)
        }
        val wiredMethods = state.connection.capabilities.filter {
            it.protocol == model.protocol && it.kind == ConnectionMethodKind.USB
        }
        val onlyWireless = wiredMethods.isNotEmpty() && wiredMethods.none { state.projection.isMethodEnabled(it.methodKey) }
        val actionable = model.primaryAction != HostConnectionPrimaryAction.WAIT &&
            model.primaryAction != HostConnectionPrimaryAction.UNAVAILABLE &&
            state.connection.phase != HostConnectionPhase.STOPPING
        primaryButton.text = context.getString(model.primaryLabelResource)
        primaryButton.contentDescription = if (model.primaryAction == HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE) {
            context.getString(R.string.host_ui_start_connection, model.identityLabel)
        } else primaryButton.text
        primaryButton.isEnabled = !stopping && model.primaryEnabled
        primaryButton.alpha = if (model.primaryEnabled) 1f else .5f
        primaryButton.visibility = if (reservePrimaryActionOnStop) View.INVISIBLE else visible(actionable)
        val pairing = idle && model.primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES &&
            model.candidates.isEmpty() && model.setupAction != null && !model.needsAttention &&
            model.methodKey !in state.connection.discovery.permissionRequiredMethods
        pairButton.visibility = visible(pairing)
        pairButton.isEnabled = model.selectionEnabled
        primaryButton.setTextColor(if (pairing) palette.primaryText else palette.buttonText)
        primaryButton.background = hostSettingsStateBackground(context,
            if (pairing) palette.surfaceElevated else palette.accent,
            palette.accentSurface, if (pairing) palette.outline else palette.accent, 10)
        disconnectButton.text = context.getString(when {
            stoppingAttempt -> R.string.host_ui_canceling_connection
            stopping -> R.string.host_ui_disconnecting
            phase == HostConnectionPhase.CONNECTING -> R.string.host_ui_cancel_connection
            displayRecovery == HostDisplayRecoveryStage.FAILED && state.connection.connectEnabled -> R.string.host_check_back
            else -> R.string.host_settings_disconnect
        })
        disconnectButton.contentDescription = disconnectButton.text
        disconnectButton.isEnabled = !stopping && model.showDisconnect
        disconnectButton.alpha = if (stopping) .65f else 1f
        disconnectButton.visibility = visible(model.showDisconnect || stopping)
        if (idle) {
            wirelessPath.visibility = visible(!onlyUsb)
            usbPath.visibility = visible(!onlyWireless)
            divider.visibility = visible(!onlyUsb && !onlyWireless)
            val showPhone = phone != null && !model.needsAttention &&
                model.primaryAction == HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE
            val hotspot = state.connection.originalHotspot[model.methodKey].takeIf {
                model.primaryEnabled && !model.needsAttention && model.primaryAction in setOf(
                    HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE, HostConnectionPrimaryAction.START_HOTSPOT_WAIT,
                )
            }
            val showCandidatePicker = model.candidateSelectionVisible && model.candidates.size > 1
            val phoneAlreadyInPicker = !sideBySide && hotspot == null && showPhone && showCandidatePicker
            phoneCaption.visibility = when {
                phoneAlreadyInPicker -> View.GONE
                showPhone || hotspot != null -> View.VISIBLE
                else -> View.INVISIBLE
            }
            wirelessTitle.visibility = visible(!phoneAlreadyInPicker)
            phoneCaption.text = context.getString(if (hotspot != null) R.string.host_settings_system_hotspot else R.string.host_ui_paired_phone)
            wirelessTitle.text = when {
                hotspot == HostOriginalHotspot.MANUAL -> context.getString(R.string.host_ui_hotspot_open_manually)
                showPhone -> phone
                hotspot != null -> context.getString(R.string.host_ui_hotspot_prepare_phone)
                else -> model.stage?.resolve(context) ?: state.connection.status
            }
            wirelessTitle.setTextColor(if (model.needsAttention) palette.danger else palette.primaryText)
            wirelessHelp.text = when (hotspot) {
                HostOriginalHotspot.STARTS_ON_CONNECT -> context.getString(R.string.host_ui_hotspot_starts_on_connect)
                HostOriginalHotspot.OBSERVED_RUNNING -> context.getString(R.string.host_ui_hotspot_already_open)
                HostOriginalHotspot.MANUAL -> context.getString(R.string.host_ui_hotspot_manual_help)
                null -> if (showPhone && model.primaryEnabled) context.getString(R.string.host_ui_ready_to_connect)
                    else model.help.resolve(context)
            }
            if (hotspot != null) {
                primaryButton.text = context.getString(if (hotspot == HostOriginalHotspot.MANUAL) R.string.host_ui_hotspot_continue
                    else R.string.host_ui_connect_now)
                primaryButton.contentDescription = primaryButton.text
            }
            renderCandidates(model, showCandidatePicker)
            usbCaption.text = state.connection.capabilities.firstOrNull { it.protocol == model.protocol }?.protocolDisplayName.orEmpty()
            usbTitle.text = if (onlyUsb) model.stage?.resolve(context) ?: state.connection.status else {
                context.getString(if (model.usbEnabled) R.string.host_ui_wired_ready else R.string.host_ui_wired_unavailable)
            }
            usbHelp.text = if (onlyUsb) model.help.resolve(context) else model.usbDescription
            usbHint.visibility = visible(model.usbEnabled && (!onlyUsb || !actionable))
            usbTitle.setTextColor(if (onlyUsb && model.needsAttention) palette.danger else if (model.usbEnabled) palette.primaryText else palette.warning)
            usbPath.alpha = if (model.usbEnabled) 1f else .75f
        } else {
            sessionIdentity.text = listOfNotNull(model.identityLabel, phone).joinToString(" · ")
            sessionIdentity.contentDescription = model.identityLabel
            sessionIdentity.visibility = visible(displayRecovery == null)
            val protocolName = state.connection.capability(model.methodKey)?.protocolDisplayName.orEmpty()
            sessionTitle.text = when {
                displayRecovery == HostDisplayRecoveryStage.RECONNECTING -> context.getString(R.string.host_display_reconnecting, protocolName)
                displayRecovery == HostDisplayRecoveryStage.WAITING_FOR_FRAME -> context.getString(R.string.host_display_waiting_frame)
                displayRecovery == HostDisplayRecoveryStage.FAILED -> context.getString(R.string.host_display_recovery_failed)
                stoppingAttempt -> context.getString(R.string.host_ui_cancel_connection_title)
                stopping -> context.getString(R.string.host_ui_disconnect_title)
                phase == HostConnectionPhase.CONNECTED -> context.getString(R.string.host_ui_connected)
                else -> state.connection.status
            }
            sessionTitle.setTextColor(if (model.needsAttention && !stopping) palette.danger else palette.primaryText)
            sessionHelp.text = when {
                displayRecovery == HostDisplayRecoveryStage.RECONNECTING -> context.getString(
                    if (landscape) R.string.host_display_landscape else R.string.host_display_portrait,
                )
                displayRecovery == HostDisplayRecoveryStage.WAITING_FOR_FRAME -> context.getString(R.string.host_display_waiting_frame_help)
                displayRecovery == HostDisplayRecoveryStage.FAILED -> state.connection.detail.ifBlank { model.help.resolve(context) }
                stopping -> context.getString(R.string.host_ui_disconnecting_help)
                pendingSetup != null -> model.help.resolve(context)
                model.needsAttention -> model.help.resolve(context)
                state.connection.detail.isNotBlank() -> state.connection.detail
                phase == HostConnectionPhase.CONNECTED -> context.getString(R.string.host_ui_projection_keeps_running)
                else -> context.getString(R.string.host_ui_connection_waiting_help)
            }
            val repair = state.connection.repair
            repairChip.visibility = visible(repair != null)
            if (repair != null) {
                repairChip.text = if (repair.stageCode.isBlank()) {
                    repair.stageLabel
                } else {
                    "${repair.stageCode} · ${repair.stageLabel}"
                }
                repairChip.setTextColor(
                    if (repair.state == HostRepairStageState.FAILED) palette.danger else palette.secondaryText,
                )
            }
            if (repair != null) {
                sessionHelp.text = context.getString(
                    if (repair.state == HostRepairStageState.FAILED) {
                        R.string.host_ui_repair_failed_help
                    } else {
                        R.string.host_ui_repairing_help
                    },
                )
                renderRepairStages(repair)
            } else {
                renderStages(state.connection.step.takeUnless { stopping || pendingSetup != null || displayRecovery != null }, model.needsAttention)
            }
        }
        placeActions(idle, onlyUsb, onlyWireless)
    }

    private fun placeActions(idle: Boolean, onlyUsb: Boolean, onlyWireless: Boolean) {
        val target: ViewGroup = if (idle && onlyUsb) usbActions else if (idle) idleButtons else sessionActions
        if (primaryButton.parent !== target) {
            (primaryButton.parent as? ViewGroup)?.removeView(primaryButton)
            if (target === usbActions) {
                target.addView(primaryButton, FrameLayout.LayoutParams(actionWidth, -2, Gravity.CENTER))
            } else {
                target.addView(primaryButton, 1, buttonLayout())
            }
        }
        if (idle && onlyUsb) {
            primaryButton.layoutParams = FrameLayout.LayoutParams(minOf(maxOf(actionWidth, primaryButton.hostRequiredWidth()), workspaceWidth), -2, Gravity.CENTER)
        } else if (idle) {
            val available = if (sideBySide && !onlyWireless) pathActionWidth else
                workspaceWidth - wirelessPath.paddingStart - wirelessPath.paddingEnd
            placeVisibleActions(idleButtons, available, actionWidth)
        } else {
            placeVisibleActions(sessionActions, workspaceWidth, sessionActionWidth)
        }
    }

    private fun placeVisibleActions(row: LinearLayout, availableWidth: Int, preferredWidth: Int) {
        val actions = (0 until row.childCount).map(row::getChildAt).filter { it.visibility != View.GONE }
        val widths = actions.map { maxOf(preferredWidth, it.hostRequiredWidth()) }
        val width = availableWidth.coerceAtLeast(1)
        val gap = context.dp(16)
        val horizontal = widths.sum() + (actions.size - 1).coerceAtLeast(0) * gap <= width
        row.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        actions.forEachIndexed { index, action ->
            action.layoutParams = buttonLayout(minOf(widths[index], width)).apply {
                marginStart = if (horizontal && index > 0) gap else 0
                topMargin = if (!horizontal && index > 0) context.dp(8) else 0
            }
        }
    }

    private fun renderCandidates(model: HostConnectionHomeModel, show: Boolean) {
        candidateHost.visibility = visible(show)
        idleButtons.layoutParams = matchWidth(top = if (show) 12 else 0)
        if (!show) {
            (candidateHost.getChildAt(0) as? Spinner)?.onItemSelectedListener = null
            candidateHost.removeAllViews()
            return
        }
        val dropdown = candidateHost.getChildAt(0) as? Spinner ?: hostCandidateDropdown(
            context, palette, model.candidates, model.selectedCandidateId, model.candidateSelectionEnabled,
        ) { id -> onConnectionCommand(HostConnectionCommand.SelectCandidate(model.methodKey, id)) }.also {
            candidateHost.addView(it, matchWidth())
        }
        dropdown.bindHostCandidateDropdown(palette, model.candidates, model.selectedCandidateId, model.candidateSelectionEnabled) { id ->
            onConnectionCommand(HostConnectionCommand.SelectCandidate(model.methodKey, id))
        }
    }

    private fun bindProtocols(model: HostConnectionHomeModel?, idle: Boolean, hasUpdate: Boolean, showDiagnostics: Boolean) {
        val choices = model?.protocolChoices.orEmpty()
        val keys = choices.map { it.protocol.value }
        if (protocolRow.childCount != keys.size || keys.indices.any { protocolRow.getChildAt(it).tag != keys[it] }) {
            protocolRow.removeAllViews()
            choices.forEach { choice ->
                protocolRow.addView(hostSettingsActionButton(context, choice.displayName, palette, onClick = {}).apply {
                    tag = choice.protocol.value
                    minWidth = 0
                    setPadding(context.dp(16), 0, context.dp(16), 0)
                    maxLines = 1
                }, LinearLayout.LayoutParams(-2, context.dp(44)))
            }
        }
        choices.forEachIndexed { index, choice ->
            (protocolRow.getChildAt(index) as Button).apply {
                text = choice.displayName
                setTextSize(TypedValue.COMPLEX_UNIT_PX, brand.textSize * .75f)
                isSelected = choice.protocol == model?.protocol
                isEnabled = model?.selectionEnabled == true && choice.selectable
                setTextColor(if (isSelected) palette.accentSurfaceText else palette.primaryText)
                background = hostSettingsStateBackground(context, if (isSelected) palette.accentSurface else Color.TRANSPARENT,
                    palette.accentSurface, Color.TRANSPARENT, 8)
                setOnClickListener {
                    if (isEnabled && !isSelected) onConnectionCommand(HostConnectionCommand.SelectProtocol(choice.protocol))
                }
            }
        }
        val showProtocol = idle && choices.size > 1 && model != null
        protocolHost.visibility = visible(showProtocol)
        brand.visibility = View.VISIBLE
        diagnosticsEntry.visibility = visible(showDiagnostics && onOpenHeadUnitCheck != null)
        diagnosticsIcon.visibility = View.GONE
        updateButton.visibility = View.GONE
        val gap = context.dp(8)
        var selectorWidth = if (showProtocol) protocolRow.hostRequiredWidth() else 0
        fun fits() = brandRow.hostRequiredWidth() + toolbarActions.hostRequiredWidth() +
            selectorWidth + (if (showProtocol) gap * 2 else gap) <= workspaceWidth
        val dropdown = showProtocol && (usesProtocolDropdown(choices.size) || !fits())
        protocolRow.visibility = visible(!dropdown)
        protocolDropdown.visibility = visible(dropdown)
        if (dropdown) {
            val binding = ProtocolDropdownBinding(choices, model.protocol, model.selectionEnabled)
            // Spinner dispatches selections after layout; a refresh must not replace its adapter in between.
            if (protocolDropdownBinding != binding) {
                protocolDropdownBinding = binding
                protocolDropdown.bindHostProtocolDropdown(palette, choices, model.protocol, model.selectionEnabled) { protocol ->
                    onConnectionCommand(HostConnectionCommand.SelectProtocol(protocol))
                }
                protocolDropdownWidth = protocolDropdown.hostRequiredWidth()
            }
            selectorWidth = protocolDropdownWidth
        } else if (protocolDropdownBinding != null) {
            protocolDropdown.onItemSelectedListener = null
            protocolDropdownBinding = null
        }
        if (!fits() && diagnosticsEntry.visibility == View.VISIBLE) {
            diagnosticsEntry.visibility = View.GONE
            diagnosticsIcon.visibility = View.VISIBLE
        }
        if (!fits()) brand.visibility = View.GONE
        val leftWidth = brandRow.hostRequiredWidth()
        val rightWidth = toolbarActions.hostRequiredWidth()
        if (showProtocol) {
            val centered = selectorWidth + 2 * (maxOf(leftWidth, rightWidth) + gap) <= workspaceWidth
            val slotWidth = minOf(selectorWidth, (workspaceWidth - leftWidth - rightWidth - gap * 2).coerceAtLeast(1))
            protocolHost.layoutParams = FrameLayout.LayoutParams(slotWidth, -1, if (centered) Gravity.CENTER else Gravity.START).apply {
                if (!centered) marginStart = leftWidth + gap
            }
        }
        // An update notice may use spare space, but must not reflow the existing toolbar.
        val noticeWidth = if (hasUpdate) updateButton.hostRequiredWidth() + context.dp(12) else 0
        val showNotice = hasUpdate && if (showProtocol) {
            selectorWidth + 2 * (maxOf(leftWidth, rightWidth + noticeWidth) + gap) <= workspaceWidth
        } else {
            leftWidth + rightWidth + noticeWidth + gap <= workspaceWidth
        }
        updateButton.visibility = visible(showNotice)
        compactUpdate = hasUpdate && !showNotice
        updateBadge.visibility = visible(compactUpdate)
        settingsButton.contentDescription = context.getString(if (compactUpdate) R.string.host_update_view else R.string.host_ui_open_connection_settings)
    }

    private fun renderRepairStages(repair: HostRepairProgressUiState) {
        stageHost.visibility = View.VISIBLE
        if (renderedRepair == repair && stageHost.childCount > 0) return
        renderedRepair = repair
        renderedStep = null
        stageHost.removeAllViews()
        stageHost.addView(hostConnectionStageBlock(context, palette,
            hostRepairStages(context, repair), stageLabelSize,
            compactAnchor = repair.stepIndex.coerceIn(0, 5)),
            FrameLayout.LayoutParams(stageWidth, -2, Gravity.CENTER))
    }

    private fun renderStages(step: HostConnectionStep?, attention: Boolean) {
        renderedRepair = null
        stageHost.visibility = when {
            step != null -> View.VISIBLE
            latestState?.connection?.phase == HostConnectionPhase.STOPPING -> View.INVISIBLE
            else -> View.GONE
        }
        if (step == null) {
            renderedStep = null
            stageHost.removeAllViews()
        } else if (renderedStep != step || renderedAttention != attention || stageHost.childCount == 0) {
            renderedStep = step
            renderedAttention = attention
            stageHost.removeAllViews()
            stageHost.addView(hostConnectionStageBlock(context, palette,
                hostConnectionStages(context, step, attention), stageLabelSize),
                FrameLayout.LayoutParams(stageWidth, -2, Gravity.CENTER))
        }
    }

    private fun updateLayout(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val spec = context.hostLayoutSpec(width, height)
        landscape = spec.isLandscape
        val widthDp = spec.widthDp
        val heightDp = spec.heightDp
        val key = "$width:$height:${context.resources.displayMetrics.density}:${spec.fontScale}"
        if (layoutKey == key) return
        layoutKey = key
        val horizontal = context.dp((widthDp * .036f).roundToInt().coerceIn(12, 72))
        workspaceWidth = (width - horizontal * 2).coerceAtLeast(1)
        val bottom = context.dp((widthDp * .04f).roundToInt().coerceIn(28, 72))
        content.setPadding(horizontal, context.dp(if (heightDp < 440) 8 else 20), horizontal, 0)
        paths.setPadding(0, 0, 0, bottom)
        session.setPadding(0, 0, 0, context.dp(28))
        val toolbarHeight = context.dp((heightDp * .095f).roundToInt().coerceIn(52, 64))
        toolbarRow.layoutParams = matchWidth().apply { this.height = toolbarHeight }
        val logoSize = context.dp((widthDp * .029f).roundToInt().coerceIn(28, 48))
        logo.layoutParams = LinearLayout.LayoutParams(logoSize, logoSize)
        brand.textSize = (widthDp * .0195f).coerceIn(18f, 32f)
        updateButton.textSize = (widthDp * .013f).coerceIn(13f, 22f)
        diagnosticsEntry.textSize = (widthDp * .0152f).coerceIn(14f, 26f)
        val heading = (widthDp * .032f).coerceIn(24f, 44f)
        val bodySize = (widthDp * .0152f).coerceIn(14f, 26f)
        val caption = (widthDp * .013f).coerceIn(13f, 22f)
        listOf(wirelessTitle, usbTitle, sessionTitle).forEach { it.textSize = heading }
        sessionTitle.minHeight = (sessionTitle.textSize * 1.35f).roundToInt()
        listOf(wirelessHelp, usbHelp, sessionHelp).forEach { it.textSize = bodySize }
        listOf(phoneCaption, usbCaption, sessionIdentity, usbHint).forEach { it.textSize = caption }
        listOf(wirelessHeader, usbHeader).forEach { header ->
            (header.getChildAt(1) as TextView).textSize = (widthDp * .0165f).coerceIn(15f, 28f)
        }
        actionWidth = context.dp((widthDp * .21f).roundToInt().coerceIn(150, 360))
        val pathPadding = context.dp((heightDp * .025f).roundToInt().coerceIn(8, 20))
        pathActionWidth = (width - horizontal * 2 - context.dp(1)) / 2 - pathPadding * 2
        val requiredPathWidth = maxOf(actionWidth, wirelessHeader.hostRequiredWidth(), usbHeader.hostRequiredWidth())
        sideBySide = spec.fitsLandscapeColumns(pathActionWidth, requiredPathWidth)
        sessionActionWidth = minOf(actionWidth, ((width - horizontal * 2 - context.dp(16)) / 2).coerceAtLeast(1))
        actionHeight = context.dp((widthDp * .043f).roundToInt().coerceIn(44, 72))
        sessionActions.minimumHeight = actionHeight
        listOf(primaryButton, disconnectButton, pairButton, failureDiagnostics, continueAfterSetup).forEach {
            it.textSize = (widthDp * .016f).coerceIn(15f, 28f)
            it.minimumHeight = actionHeight
        }
        usbHint.minimumHeight = actionHeight
        usbActions.layoutParams = matchWidth()
        stageWidth = minOf(width - horizontal * 2, context.dp(640))
        stageLabelSize = (widthDp * .0135f).coerceIn(12f, 24f)
        val stageLineHeight = TextView(context).apply { textSize = stageLabelSize; includeFontPadding = false }.lineHeight
        stageHost.minimumHeight = maxOf(context.dp(32), stageLineHeight)
        renderedStep = null
        stageHost.removeAllViews()
        applyCopyWidth(width - horizontal * 2)
        paths.removeAllViews()
        paths.orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val dividerParams = if (sideBySide) LinearLayout.LayoutParams(context.dp(1), -1) else LinearLayout.LayoutParams(-1, context.dp(1))
        // Stacked cards share the spare height, not the space needed for their text and controls.
        val pathParams = { if (sideBySide) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, -2, 1f) }
        paths.addView(wirelessPath, pathParams())
        paths.addView(divider, dividerParams)
        paths.addView(usbPath, pathParams())
        listOf(wirelessPath, usbPath).forEach { it.setPadding(pathPadding, context.dp(12), pathPadding, 0) }
        wirelessActions.layoutParams = matchWidth().apply {
            bottomMargin = context.dp(if (sideBySide) 0 else 12)
        }
        latestState?.let(::render)
    }

    private fun applyCopyWidth(contentWidth: Int) {
        val maximum = minOf(externalStageMaxWidth, contentWidth, context.dp(1040))
        listOf(sessionTitle, sessionHelp, sessionIdentity).forEach { it.maxWidth = maximum }
        stageHost.layoutParams = matchWidth(top = 18)
    }

    private fun performPrimaryAction() {
        val model = latestModel ?: return
        if (!model.primaryEnabled || latestState?.connection?.phase == HostConnectionPhase.STOPPING) return
        when (model.primaryAction) {
            HostConnectionPrimaryAction.RETRY -> onRetryConnection()
            HostConnectionPrimaryAction.REPAIR_CONTROLLER ->
                onConnectionCommand(HostConnectionCommand.RepairProjectionController(model.methodKey))
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION -> onConnectionCommand(HostConnectionCommand.ReturnToProjection)
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            HostConnectionPrimaryAction.START_HOTSPOT_WAIT -> onConnectionCommand(HostConnectionCommand.Start(model.methodKey, model.selectedCandidateId))
            HostConnectionPrimaryAction.REFRESH_DEVICES -> onConnectionCommand(HostConnectionCommand.RefreshCandidates(model.methodKey))
            HostConnectionPrimaryAction.OPEN_SETUP -> model.setupAction?.let(onSetupAction)
            HostConnectionPrimaryAction.UNAVAILABLE, HostConnectionPrimaryAction.WAIT -> Unit
        }
    }

    private fun openSettingsOrUpdate() {
        if (compactUpdate && latestState?.appUpdate?.hasUpdate == true && latestState?.connection?.phase == HostConnectionPhase.IDLE) {
            onOpenSoftwareUpdates()
        } else onOpenSettings()
    }

    override fun setStageMaxWidth(widthPixels: Int) {
        externalStageMaxWidth = widthPixels.coerceAtLeast(1)
        applyCopyWidth((view.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels))
    }

    override fun close() {
        settingsButton.setOnClickListener(null)
        updateButton.setOnClickListener(null)
        diagnosticsEntry.setOnClickListener(null)
        diagnosticsIcon.setOnClickListener(null)
        failureDiagnostics.setOnClickListener(null)
        continueAfterSetup.setOnClickListener(null)
        primaryButton.setOnClickListener(null)
        disconnectButton.setOnClickListener(null)
        pairButton.setOnClickListener(null)
        protocolDropdown.onItemSelectedListener = null
        (candidateHost.getChildAt(0) as? Spinner)?.onItemSelectedListener = null
        for (i in 0 until protocolRow.childCount) protocolRow.getChildAt(i).setOnClickListener(null)
    }

    private fun centeredCopy(vararg texts: TextView): LinearLayout = column().apply {
        gravity = Gravity.CENTER
        texts.forEachIndexed { index, child ->
            addView(child, matchWrap().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = context.dp(if (index == 0) 0 else 12)
            })
        }
    }

    private fun copyViewport(copy: View): ScrollView = ScrollView(context).apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        addView(copy, ViewGroup.LayoutParams(-1, -2))
    }

    private fun pathHeader(icon: Int, label: Int): LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        addView(ImageView(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(palette.accent)
        }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
        addView(text(context.getString(label)).apply { contentDescription = text }, matchWrap().apply { marginStart = context.dp(10) })
    }

    private fun text(value: String, bold: Boolean = false, secondary: Boolean = false): TextView = TextView(context).apply {
        text = value
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(if (secondary) palette.secondaryText else palette.primaryText)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun actionButton(primary: Boolean, onClick: () -> Unit): Button = hostSettingsActionButton(
        context, "", palette, primary = primary, onClick = onClick,
    ).apply {
        minHeight = 0
        minWidth = 0
        setPadding(context.dp(16), 0, context.dp(16), 0)
        maxLines = 2
    }

    private fun column(): LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun buttonLayout(width: Int = actionWidth) =
        LinearLayout.LayoutParams(width, -2).apply { gravity = Gravity.CENTER_HORIZONTAL }
    private fun matchWrap() = LinearLayout.LayoutParams(-2, -2)
    private fun matchWidth(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(top) }
    private fun matchParent() = FrameLayout.LayoutParams(-1, -1)
    private fun visible(value: Boolean) = if (value) View.VISIBLE else View.GONE
}

const val HOST_APP_UPDATE_TAG = "host-app-update"
const val HOST_APP_UPDATE_BADGE_TAG = "host-app-update-badge"

private class CenteredImageButton(context: Context) : ImageButton(context) {
    init {
        scaleType = ImageView.ScaleType.MATRIX
        minimumWidth = 0
        minimumHeight = 0
        setPadding(0, 0, 0, 0)
    }
    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        centerDrawable(width, height)
    }
    override fun setImageResource(resourceId: Int) {
        super.setImageResource(resourceId)
        centerDrawable(width, height)
    }
    private fun centerDrawable(width: Int, height: Int) {
        val image = drawable ?: return
        if (width <= 0 || height <= 0) return
        imageMatrix = Matrix().apply { setTranslate((width - image.intrinsicWidth) / 2f, (height - image.intrinsicHeight) / 2f) }
    }
}

internal const val HOST_PROTOCOL_SELECTOR_TAG = "host_protocol_selector"
internal const val HOST_WIRED_PATH_CARD_TAG = "host_wired_path_card"
internal const val HOST_WIRELESS_PATH_CARD_TAG = "host_wireless_path_card"
internal const val HOST_CONNECTION_SESSION_TAG = "host_connection_session"
