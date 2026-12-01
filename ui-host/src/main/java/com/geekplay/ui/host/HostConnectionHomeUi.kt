package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.geekplay.projection.RequiredUserAction

class HostConnectionHomeUi(
    private val context: Context,
    productDisplayName: String,
    private val palette: HostSettingsPalette,
    onOpenSettings: () -> Unit,
    private val onRetryConnection: () -> Unit,
    private val onConnectionCommand: (HostConnectionCommand) -> Unit,
    private val onSetupAction: (HostConnectionSetupAction) -> Unit = {},
) : HostWaitingUi {
    override val view = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Reparent before measurement, not after layout; otherwise a viewport transition can
            // leave an action measured with the previous layout's full-width parameters.
            updateResponsiveLayout(
                View.MeasureSpec.getSize(widthMeasureSpec),
                View.MeasureSpec.getSize(heightMeasureSpec),
            )
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        setBackgroundColor(palette.background)
        isClickable = true
    }

    private val scroll = ScrollView(context).apply {
        isFillViewport = true
        clipToPadding = false
    }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val navigationPane = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val wideToolbar = FrameLayout(context)
    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val logo = hostProductLogo(context, productDisplayName)
    private val brand = homeText(
        productDisplayName,
        sizeSp = 21f,
        color = palette.primaryText,
        bold = true,
    ).apply { isSingleLine = true }
    private val headerSpacer = View(context)
    private val settingsButton = CenteredImageButton(context).apply {
        setImageResource(R.drawable.ic_host_settings)
        scaleType = ImageView.ScaleType.CENTER
        imageTintList = ColorStateList.valueOf(palette.primaryText)
        background = hostSettingsStateBackground(
            context = context,
            normalColor = Color.TRANSPARENT,
            focusedColor = palette.surfaceElevated,
            outlineColor = Color.TRANSPARENT,
            radiusDp = 24,
        )
        contentDescription = context.getString(R.string.host_ui_open_connection_settings)
        setOnClickListener { onOpenSettings() }
    }
    private val railSettingsLabel = homeText(
        context.getString(R.string.host_settings_title),
        sizeSp = 15f,
        color = palette.primaryText,
        bold = true,
    )
    private val railSettingsAction = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, context.dp(8), 0)
        isClickable = true
        isFocusable = true
        background = hostSettingsStateBackground(
            context = context,
            normalColor = Color.TRANSPARENT,
            focusedColor = palette.surfaceElevated,
            outlineColor = Color.TRANSPARENT,
            radiusDp = 14,
        )
        setOnClickListener { onOpenSettings() }
        addView(
            railSettingsLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = context.dp(8) },
        )
    }
    private val body = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
    }
    /**
     * Ring + four stages for an attempt in progress.
     *
     * A connecting session is the one moment the user needs progress, so it gets its own block at
     * the top of the active path instead of being folded into the idle device list.
     */
    private val connectingBlock = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
    }
    private var renderedStep: HostConnectionStep? = null
    private var renderedAttention = false
    private var renderedCompactLayout = false
    private val protocolShelf = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val protocolCaption = homeText(
        context.getString(R.string.host_ui_phone_projection),
        sizeSp = 13f,
        color = palette.secondaryText,
        bold = true,
    ).apply {
        isSingleLine = true
    }
    private val protocolBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        tag = HOST_PROTOCOL_SELECTOR_TAG
    }
    private val statusCard = homeCard().apply {
        tag = HOST_WIRELESS_PATH_CARD_TAG
    }

    private val protocolRow = homeChoiceRow().apply {
        setPadding(context.dp(2), context.dp(2), context.dp(2), context.dp(2))
        background = hostSettingsStateBackground(
            context = context,
            normalColor = palette.surfaceElevated,
            focusedColor = palette.surfaceElevated,
            outlineColor = palette.outline,
            radiusDp = 14,
        )
    }
    private val protocolDropdown = hostProtocolDropdown(
        context = context,
        palette = palette,
    )
    private val deviceLabel = homeLabel(R.string.host_ui_choose_wireless_device)
    private val deviceColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val usbCard = homeCard().apply {
        gravity = Gravity.TOP
        tag = HOST_WIRED_PATH_CARD_TAG
    }
    private val widePathDivider = View(context).apply {
        setBackgroundColor(palette.outline)
    }
    private val usbTitle = homeText(
        context.getString(R.string.host_ui_wired_connection),
        sizeSp = 22f,
        color = palette.primaryText,
        bold = true,
    ).apply {
        contentDescription = context.getString(R.string.host_ui_wired_connection)
    }
    private val usbHeader = homePathHeader(
        iconResource = R.drawable.ic_connection_usb,
        title = usbTitle,
    )
    private val usbStatus = homeText(
        context.getString(R.string.host_ui_wired_ready),
        sizeSp = 18f,
        color = palette.primaryText,
        bold = true,
    )
    private val usbDescription = homeText(
        " ",
        sizeSp = 14f,
        color = palette.secondaryText,
    )
    private val usbWaiting = homeText(
        context.getString(R.string.host_ui_waiting_for_usb),
        sizeSp = 16f,
        color = palette.secondaryText,
    ).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(16), 0, context.dp(16), 0)
        background = hostRoundedBackground(context, palette.surfaceElevated, 12)
    }
    private val wirelessTitle = homeText(
        context.getString(R.string.host_ui_wireless_connection),
        sizeSp = 22f,
        color = palette.primaryText,
        bold = true,
    ).apply {
        contentDescription = context.getString(R.string.host_ui_wireless_connection)
    }
    private val wirelessHeader = homePathHeader(
        iconResource = R.drawable.ic_connection_wireless,
        title = wirelessTitle,
    )

    private val statusEyebrow = homeText(
        context.getString(R.string.host_ui_current_connection),
        sizeSp = 13f,
        color = palette.accent,
        bold = true,
    )
    private val identity = homeText(
        "",
        sizeSp = 17f,
        color = palette.secondaryText,
        bold = true,
    )
    private val stage = homeText(
        "",
        sizeSp = 28f,
        color = palette.primaryText,
        bold = true,
    ).apply {
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val help = homeText(
        "",
        sizeSp = 16f,
        color = palette.secondaryText,
    ).apply {
        maxLines = 4
    }
    private val idleWirelessActions = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    private val wirelessPrompt = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val wirelessPromptText = homeText(
        "",
        sizeSp = 14f,
        color = palette.secondaryText,
    ).apply {
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
    }
    private val primaryButton = homeActionButton(
        text = context.getString(R.string.host_ui_connect_now),
        emphasized = true,
    ) { performPrimaryAction() }
    private val disconnectButton = homeActionButton(
        text = context.getString(R.string.host_settings_disconnect),
        emphasized = false,
    ) {
        onConnectionCommand(HostConnectionCommand.Disconnect)
    }.apply {
        contentDescription = context.getString(R.string.host_settings_disconnect)
    }
    private val wideActions = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val pairButton = homeActionButton(
        text = context.getString(R.string.host_ui_pair_phone),
        emphasized = true,
    ) {
        // The host owns external settings navigation; the view never opens system activities.
        val model = latestModel
        if (model?.primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES &&
            model.selectionEnabled &&
            model.setupAction == HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS
        ) {
            onSetupAction(HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS)
        }
    }

    private var latestState: HostUiState? = null
    private var latestModel: HostConnectionHomeModel? = null
    private var lastLayoutKey: String? = null
    private var externalStageMaxWidth = Int.MAX_VALUE
    private var wideLayout = false
    private var compactLayout = false
    private var protocolRailLayout = false
    private var ultraWide720Layout = false
    private var protocolInToolbar = false
    private var toolbarNeedsDropdown = false

    /**
     * Spacers that pin the actions of the ultra-wide toolbar layout to the bottom of their cards.
     *
     * They only carry weight in that layout, where both cards are stretched to a fixed height.
     */
    private val usbActionSpacer = View(context)
    private val wirelessActionSpacer = View(context)


    init {
        header.addView(logo, LinearLayout.LayoutParams(context.dp(36), context.dp(36)))
        header.addView(
            brand,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = context.dp(12) },
        )
        header.addView(headerSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(
            settingsButton,
            LinearLayout.LayoutParams(context.dp(48), context.dp(48)),
        )

        protocolBar.addView(
            protocolRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        protocolBar.addView(
            protocolDropdown,
            LinearLayout.LayoutParams(0, context.dp(44), 1f),
        )
        protocolShelf.addView(protocolCaption)
        protocolShelf.addView(
            protocolBar,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(12)
            },
        )
        usbCard.addView(usbHeader)
        usbCard.addView(usbStatus, matchWidth(topMarginDp = 10))
        usbCard.addView(usbDescription, matchWidth(topMarginDp = 8))
        usbCard.addView(usbActionSpacer, fillerSpace(enabled = false))
        usbCard.addView(
            usbWaiting,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                context.dp(TOUCH_TARGET_MIN_DP),
            ).apply {
                topMargin = context.dp(12)
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )

        statusCard.addView(statusEyebrow)
        statusCard.addView(wirelessHeader, matchWidth(topMarginDp = 8))
        statusCard.addView(stage, matchWidth(topMarginDp = 10))
        statusCard.addView(deviceLabel, matchWidth(topMarginDp = 14))
        statusCard.addView(deviceColumn, matchWidth(topMarginDp = 8))
        statusCard.addView(wirelessActionSpacer, fillerSpace(enabled = false))
        statusCard.addView(idleWirelessActions, matchWidth())
        statusCard.addView(primaryButton, matchWidth(topMarginDp = 16, minHeightDp = 52))
        statusCard.addView(help, matchWidth(topMarginDp = 14))
        wirelessPrompt.addView(
            wirelessPromptText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        statusCard.addView(wirelessPrompt, matchWidth(topMarginDp = 14))
        statusCard.addView(identity, matchWidth(topMarginDp = 12))
        statusCard.addView(
            disconnectButton,
            matchWidth(topMarginDp = 10, minHeightDp = 50),
        )

        content.addView(header, matchWidth())
        content.addView(protocolShelf, matchWidth(topMarginDp = 8))
        content.addView(body, matchWidth(topMarginDp = 14))
        scroll.addView(
            content,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        view.addView(scroll, matchParent())
        updateResponsiveLayout(
            context.resources.displayMetrics.widthPixels,
            context.resources.displayMetrics.heightPixels,
        )
    }

    override fun render(state: HostUiState) {
        latestState = state
        val model = HostConnectionHomeResolver.resolve(
            state,
            context.getString(R.string.host_ui_usb_charge_only_description),
        ) ?: run {
            latestModel = null
            statusEyebrow.text = context.getString(R.string.host_ui_current_connection)
            statusEyebrow.setTextColor(palette.accent)
            identity.text = ""
            stage.text = state.connection.status
            help.text = ""
            primaryButton.visibility = View.GONE
            pairButton.visibility = View.GONE
            disconnectButton.visibility = View.GONE
            clearCandidateButtons()
            clearProtocolButtons()
            protocolShelf.visibility = View.GONE
            usbCard.visibility = View.GONE
            renderConnectingBlock(step = null, attention = false)
            return
        }
        latestModel = model
        val pairingEmptyState =
            ultraWide720Layout &&
                state.connection.phase == HostConnectionPhase.IDLE &&
                model.primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES &&
                !model.needsAttention &&
                model.setupAction == HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS
        protocolShelf.visibility = View.VISIBLE
        bindProtocolSelector(model)

        statusEyebrow.text = context.getString(
            when {
                model.needsAttention -> R.string.host_ui_connection_needs_attention
                state.connection.phase == HostConnectionPhase.IDLE ->
                    R.string.host_settings_next_connection
                else -> R.string.host_ui_current_connection
            },
        )
        statusEyebrow.setTextColor(if (model.needsAttention) palette.danger else palette.accent)
        updateStatusChrome(state)
        stage.text =
            if (model.needsAttention) {
                model.stage?.resolve(context) ?: state.connection.status
            } else if (ultraWide720Layout &&
                state.connection.phase == HostConnectionPhase.IDLE &&
                model.primaryAction == HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE &&
                model.selectedCandidateId != null
            ) {
                model.candidates.firstOrNull { it.id == model.selectedCandidateId }?.name
                    ?: model.stage?.resolve(context).orEmpty()
            } else if (ultraWide720Layout &&
                state.connection.phase == HostConnectionPhase.IDLE &&
                model.primaryAction == HostConnectionPrimaryAction.REFRESH_DEVICES &&
                !model.needsAttention
            ) {
                context.getString(
                    if (pairingEmptyState) R.string.host_ui_add_phone
                    else R.string.host_ui_no_phone_found,
                )
            } else {
                model.stage?.resolve(context) ?: state.connection.status
            }
        help.text = model.help.resolve(context)
        if (pairingEmptyState) help.setText(R.string.host_ui_pair_phone_description)
        stage.setTextColor(if (model.needsAttention) palette.danger else palette.primaryText)
        val phase = state.connection.phase
        val attemptMethod = state.connection.activeMethod ?: model.methodKey.takeIf {
            phase != HostConnectionPhase.IDLE
        }
        val activeCapability = attemptMethod?.let(state.connection::capability)
        val connectionPathTitle =
            activeCapability?.connectionDisplayName
                ?: context.getString(R.string.host_ui_wireless_connection)
        wirelessTitle.text = connectionPathTitle
        wirelessTitle.contentDescription = connectionPathTitle
        identity.text = if (activeCapability == null) model.identityLabel else ""
        if (activeCapability != null) identity.visibility = View.GONE
        (wirelessHeader.getChildAt(0) as ImageView).setImageResource(
            if (activeCapability?.kind == com.geekplay.projection.ConnectionMethodKind.USB) {
                R.drawable.ic_connection_usb
            } else {
                R.drawable.ic_connection_wireless
            },
        )
        wirelessPromptText.text = model.help.resolve(context)
        primaryButton.text = context.getString(model.primaryLabelResource)
        primaryButton.contentDescription = when (model.primaryAction) {
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE ->
                context.getString(
                    R.string.host_ui_start_connection,
                    model.identityLabel,
                )
            HostConnectionPrimaryAction.START_HOTSPOT_WAIT ->
                context.getString(R.string.host_ui_start_hotspot_wait)
            HostConnectionPrimaryAction.REFRESH_DEVICES ->
                context.getString(R.string.host_settings_refresh_devices)
            HostConnectionPrimaryAction.OPEN_SETUP ->
                context.getString(model.primaryLabelResource)
            HostConnectionPrimaryAction.UNAVAILABLE ->
                context.getString(R.string.host_settings_connection_unavailable)
            HostConnectionPrimaryAction.RETRY ->
                context.getString(R.string.host_ui_retry_connection)
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION ->
                context.getString(R.string.host_ui_return_to_projection)
            HostConnectionPrimaryAction.WAIT ->
                context.getString(model.primaryLabelResource)
        }
        primaryButton.isEnabled = model.primaryEnabled
        primaryButton.visibility = if (model.primaryAction == HostConnectionPrimaryAction.UNAVAILABLE) {
            View.GONE
        } else {
            View.VISIBLE
        }
        primaryButton.alpha = if (model.primaryEnabled) 1f else 0.42f
        primaryButton.setTextColor(if (pairingEmptyState) palette.accent else palette.buttonText)
        primaryButton.background = hostSettingsStateBackground(
            context,
            if (pairingEmptyState) Color.TRANSPARENT else palette.accent,
            palette.accentSurface,
            if (pairingEmptyState) palette.outline else palette.accent,
            14,
        )
        pairButton.visibility = if (pairingEmptyState) View.VISIBLE else View.GONE
        pairButton.isEnabled = model.selectionEnabled
        disconnectButton.visibility = if (model.showDisconnect) View.VISIBLE else View.GONE
        val useWirelessPrompt = protocolRailLayout
        wirelessPrompt.visibility = if (useWirelessPrompt) View.VISIBLE else View.GONE
        help.visibility = when {
            state.connection.problem?.requiredAction == RequiredUserAction.RESTART_APP -> View.VISIBLE
            useWirelessPrompt -> View.GONE
            model.primaryAction == HostConnectionPrimaryAction.UNAVAILABLE -> View.VISIBLE
            wideLayout && compactLayout && !protocolRailLayout -> View.GONE
            else -> View.VISIBLE
        }

        val attemptOwnsScreen = phase == HostConnectionPhase.CONNECTING ||
            phase == HostConnectionPhase.STOPPING ||
            (phase == HostConnectionPhase.FAILED && model.needsAttention)
        renderConnectingBlock(
            step = state.connection.step.takeIf { attemptOwnsScreen && phase != HostConnectionPhase.STOPPING },
            attention = phase == HostConnectionPhase.FAILED,
        )
        renderProtocols(model)
        renderCandidates(model)
        placeWirelessActions(state.connection.phase == HostConnectionPhase.IDLE)
        usbCard.alpha = if (model.usbEnabled) 1f else 0.72f
        val showSecondaryUsbPath =
            !(ultraWide720Layout &&
                activeCapability?.kind == com.geekplay.projection.ConnectionMethodKind.USB)
        usbCard.visibility =
            if (showSecondaryUsbPath && !attemptOwnsScreen) View.VISIBLE else View.GONE
        widePathDivider.visibility =
            if (showSecondaryUsbPath && !attemptOwnsScreen) View.VISIBLE else View.GONE
        usbStatus.text = context.getString(
            if (model.usbEnabled) {
                R.string.host_ui_wired_ready
            } else {
                R.string.host_ui_wired_unavailable
            },
        )
        usbStatus.setTextColor(
            if (model.usbEnabled) palette.primaryText else palette.warning,
        )
        usbDescription.text = model.usbDescription
        usbWaiting.text = context.getString(
            if (model.usbEnabled) R.string.host_ui_waiting_for_usb
            else R.string.host_ui_wired_unavailable,
        )
    }

    override fun setStageMaxWidth(widthPixels: Int) {
        externalStageMaxWidth = widthPixels.coerceAtLeast(1)
        stage.maxWidth = externalStageMaxWidth
        help.maxWidth = externalStageMaxWidth
    }

    override fun close() {
        settingsButton.setOnClickListener(null)
        railSettingsAction.setOnClickListener(null)
        clearProtocolButtons()
        protocolDropdown.onItemSelectedListener = null
        clearCandidateButtons()
        primaryButton.setOnClickListener(null)
        disconnectButton.setOnClickListener(null)
        pairButton.setOnClickListener(null)
    }

    private fun performPrimaryAction() {
        val model = latestModel ?: return
        if (!model.primaryEnabled) return
        when (model.primaryAction) {
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            HostConnectionPrimaryAction.START_HOTSPOT_WAIT,
            ->
                onConnectionCommand(
                    HostConnectionCommand.Start(
                        model.methodKey,
                        model.selectedCandidateId,
                    ),
                )
            HostConnectionPrimaryAction.REFRESH_DEVICES ->
                onConnectionCommand(
                    HostConnectionCommand.RefreshCandidates(model.methodKey),
                )
            HostConnectionPrimaryAction.OPEN_SETUP ->
                model.setupAction?.let(onSetupAction)
            HostConnectionPrimaryAction.UNAVAILABLE -> Unit
            HostConnectionPrimaryAction.RETRY -> onRetryConnection()
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION ->
                onConnectionCommand(HostConnectionCommand.ReturnToProjection)
            HostConnectionPrimaryAction.WAIT -> Unit
        }
    }

    private fun renderConnectingBlock(step: HostConnectionStep?, attention: Boolean) {
        if (step == null) {
            connectingBlock.visibility = View.GONE
            renderedStep = null
            renderedAttention = false
            (connectingBlock.parent as? ViewGroup)?.removeView(connectingBlock)
            return
        }
        if (renderedStep != step || renderedAttention != attention ||
            renderedCompactLayout != compactLayout || connectingBlock.parent == null
        ) {
            renderedStep = step
            renderedAttention = attention
            renderedCompactLayout = compactLayout
            connectingBlock.removeAllViews()
            connectingBlock.addView(
                hostConnectionStageBlock(
                    context = context,
                    palette = palette,
                    stages = hostConnectionStages(
                        context = context,
                        step = step,
                        failed = attention,
                    ),
                    progress = hostConnectionStepFraction(step),
                    coreText = if (attention) "!" else (step.ordinal + 1).toString(),
                    attention = attention,
                    ringSizeDp = if (compactLayout) 96 else 176,
                    labelSizeSp = if (compactLayout) 11f else 13f,
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        if (connectingBlock.parent == null) {
            val anchor = statusCard.indexOfChild(statusEyebrow)
            statusCard.addView(
                connectingBlock,
                anchor.coerceAtLeast(0),
                matchWidth(bottomMarginDp = 16),
            )
        }
        connectingBlock.visibility = View.VISIBLE
    }

    private fun renderCandidates(model: HostConnectionHomeModel) {
        deviceLabel.visibility = View.GONE
        deviceColumn.visibility = if (model.candidateSelectionVisible) View.VISIBLE else View.GONE
        if (!model.candidateSelectionVisible) {
            clearCandidateButtons()
            return
        }
        val existing = deviceColumn.getChildAt(0) as? Spinner
        if (existing != null && deviceColumn.childCount == 1) {
            existing.bindHostCandidateDropdown(
                palette = palette,
                candidates = model.candidates,
                selectedCandidateId = model.selectedCandidateId,
                selectionEnabled = model.candidateSelectionEnabled,
            ) { candidateId ->
                onConnectionCommand(
                    HostConnectionCommand.SelectCandidate(
                        model.methodKey,
                        candidateId,
                    ),
                )
            }
            return
        }
        clearCandidateButtons()
        deviceColumn.addView(
            hostCandidateDropdown(
                context = context,
                palette = palette,
                candidates = model.candidates,
                selectedCandidateId = model.selectedCandidateId,
                selectionEnabled = model.candidateSelectionEnabled,
            ) { candidateId ->
                onConnectionCommand(
                    HostConnectionCommand.SelectCandidate(
                        model.methodKey,
                        candidateId,
                    ),
                )
            },
            matchWidth(minHeightDp = 52),
        )
        relayoutCandidateSelection()
    }

    private fun renderProtocols(model: HostConnectionHomeModel) {
        val keys = model.protocolChoices.map { it.protocol.value }
        val reusable =
            protocolRow.childCount == keys.size &&
                keys.indices.all { index ->
                    protocolRow.getChildAt(index).tag == keys[index]
                }
        if (!reusable) {
            clearProtocolButtons()
            model.protocolChoices.forEachIndexed { index, choice ->
                protocolRow.addView(
                    homeChoiceButton(choice.displayName) {}.apply {
                        tag = choice.protocol.value
                    },
                    weightedChoice(startMargin = if (index == 0) 0 else 10),
                )
            }
        }
        model.protocolChoices.forEachIndexed { index, choice ->
            val button = protocolRow.getChildAt(index) as Button
            button.text = choice.displayName
            button.setOnClickListener {
                selectProtocol(choice)
            }
            renderProtocolChoice(
                button,
                selected = choice.protocol == model.protocol,
                enabled = model.selectionEnabled && choice.selectable,
            )
        }
        relayoutProtocolChoices()
    }

    private fun bindProtocolSelector(model: HostConnectionHomeModel) {
        // Two or three protocols remain faster as direct choices. The dropdown is only the
        // scale path for a larger catalog; it is not a second protocol-selection abstraction.
        //
        // Inside a phone-width toolbar the brand and the settings action already consume most of
        // the row, so a third chip would be clipped. The same dropdown then takes over.
        val toolbarTooNarrow = protocolInToolbar &&
            (toolbarNeedsDropdown || (compactLayout && model.protocolChoices.size > 2))
        val useDropdown = usesProtocolDropdown(model.protocolChoices.size) || toolbarTooNarrow
        protocolRow.visibility = if (useDropdown) View.GONE else View.VISIBLE
        protocolDropdown.visibility = if (useDropdown) View.VISIBLE else View.GONE
        if (!useDropdown) return
        protocolDropdown.bindHostProtocolDropdown(
            palette = palette,
            choices = model.protocolChoices,
            selectedProtocol = model.protocol,
            selectionEnabled = model.selectionEnabled,
        ) { protocol ->
            onConnectionCommand(HostConnectionCommand.SelectProtocol(protocol))
        }
    }

    private fun clearProtocolButtons() {
        for (index in 0 until protocolRow.childCount) {
            protocolRow.getChildAt(index).setOnClickListener(null)
        }
        protocolRow.removeAllViews()
    }

    private fun clearCandidateButtons() {
        for (index in 0 until deviceColumn.childCount) {
            val child = deviceColumn.getChildAt(index)
            val spinner = child as? android.widget.Spinner
            if (spinner != null) {
                spinner.onItemSelectedListener = null
            } else {
                child.setOnClickListener(null)
            }
        }
        deviceColumn.removeAllViews()
    }

    private fun selectProtocol(choice: HostProtocolChoice) {
        val state = latestState ?: return
        if (
            !state.connection.connectEnabled ||
            !choice.selectable ||
            state.projection.selectedProtocol == choice.protocol
        ) {
            return
        }
        onConnectionCommand(
            HostConnectionCommand.SelectProtocol(choice.protocol),
        )
    }

    private fun renderProtocolChoice(button: Button, selected: Boolean, enabled: Boolean) {
        button.isSelected = selected
        button.isEnabled = enabled
        button.alpha = if (enabled) 1f else 0.5f
        button.setTextColor(
            if (selected) palette.accentSurfaceText else palette.primaryText,
        )
        button.typeface = Typeface.create(
            if (selected) "sans-serif-medium" else "sans-serif",
            Typeface.NORMAL,
        )
        button.background = hostSettingsStateBackground(
            context = context,
            normalColor = if (selected) palette.accentSurface else Color.TRANSPARENT,
            focusedColor = palette.accentSurface,
            outlineColor = Color.TRANSPARENT,
            radiusDp = 11,
        )
    }

    private fun updateResponsiveLayout(viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val density = context.resources.displayMetrics.density
        val widthDp = viewWidth / density
        val heightDp = viewHeight / density
        // A 640x360dp phone landscape already has room for two ~300dp paths. Requiring 680dp
        // forced that window into the stacked layout and pushed the wireless action off screen.
        val wide = viewWidth > viewHeight && widthDp >= SIDE_BY_SIDE_MIN_WIDTH_DP
        val compact = widthDp <= 480f || heightDp <= 440f
        // One structure at every size: a toolbar plus the two symmetric paths. The old left
        // protocol rail was a third information architecture and made a wide window look nothing
        // like the head-unit home, so it is gone.
        val ultraWide720 = HostLayoutSpec.resolve(viewWidth, viewHeight, density).isUltraWide720Landscape
        val narrowToolbar = widthDp < TOOLBAR_TWO_CHIPS_MIN_WIDTH_DP
        val verticalPadding = context.dp(if (ultraWide720) 28 else if (compact) 4 else 20)
        val widePathHeight = if (ultraWide720) {
            viewHeight - verticalPadding * 2 -
                context.dp(ULTRA_WIDE_TOOLBAR_HEIGHT_DP) - context.dp(ULTRA_WIDE_PATH_TOP_MARGIN_DP)
        } else {
            0
        }
        val layoutKey = "$wide:$compact:$ultraWide720:$narrowToolbar:$widePathHeight"
        if (lastLayoutKey == layoutKey) return
        lastLayoutKey = layoutKey
        wideLayout = wide
        compactLayout = compact
        protocolRailLayout = false
        ultraWide720Layout = ultraWide720
        toolbarNeedsDropdown = narrowToolbar

        // Keep the logo while giving a phone-width selector enough room for its current value.
        brand.visibility = if (narrowToolbar) View.GONE else View.VISIBLE
        val logoSize = context.dp(if (compact) 28 else 36)
        logo.layoutParams = LinearLayout.LayoutParams(logoSize, logoSize)
        brand.textSize = if (compact) 18f else 21f
        primaryButton.textSize = if (ultraWide720) 18f else 15f
        pairButton.textSize = if (ultraWide720) 18f else 15f
        railSettingsLabel.textSize = if (ultraWide720) 18f else 15f
        settingsButton.layoutParams =
            LinearLayout.LayoutParams(
                context.dp(if (compact) 44 else 48),
                context.dp(if (compact) 44 else 48),
            )
        stage.textSize = if (ultraWide720) 32f else if (compact) 16f else 24f
        stage.maxLines = if (compact) 2 else 3
        help.textSize = if (ultraWide720) 18f else if (compact) 14f else 16f
        usbTitle.textSize = if (ultraWide720) 18f else if (compact) 17f else 22f
        usbStatus.textSize = if (ultraWide720) 32f else if (compact) 16f else 18f
        usbDescription.textSize = if (ultraWide720) 18f else 14f
        wirelessTitle.textSize = if (ultraWide720) 18f else if (compact) 17f else 22f
        val horizontalPadding = context.dp(if (ultraWide720) 72 else if (compact) 12 else 28)
        content.setPadding(
            horizontalPadding,
            verticalPadding,
            horizontalPadding,
            verticalPadding,
        )
        placeHomeStructure()
        body.removeAllViews()
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.gravity = Gravity.TOP
        body.setPadding(0, 0, 0, 0)
        body.background =
            if (ultraWide720) hostRoundedBackground(context, palette.surface, 24)
            else null
        val cardHorizontalPadding =
            context.dp(
                when {
                    ultraWide720 -> 32
                    compact -> 10
                    else -> 24
                },
            )
        val cardVerticalPadding =
            context.dp(
                when {
                    ultraWide720 -> 32
                    compact -> 10
                    else -> 24
                },
            )
        protocolShelf.orientation = LinearLayout.HORIZONTAL
        // Inside the toolbar the chips sit immediately before the settings action, so they read
        // as one control group on the right edge of the bar.
        protocolShelf.gravity =
            if (protocolInToolbar) {
                Gravity.END or Gravity.CENTER_VERTICAL
            } else {
                Gravity.CENTER_VERTICAL
            }
        // The protocol caption is a desktop-width affordance. In a compact window it would be
        // squeezed into the same band as the protocol choices, so the choices stand alone.
        protocolCaption.visibility =
            if (ultraWide720 || compact || protocolInToolbar) View.GONE else View.VISIBLE
        protocolBar.setPadding(0, 0, 0, 0)
        // Inside the toolbar the bar is full width, so its own gravity decides where the chips
        // land: right-aligned, immediately before the settings action.
        protocolBar.gravity =
            if (protocolInToolbar) {
                Gravity.END or Gravity.CENTER_VERTICAL
            } else {
                Gravity.CENTER_VERTICAL
            }
        statusCard.setPadding(
            cardHorizontalPadding,
            cardVerticalPadding,
            cardHorizontalPadding,
            cardVerticalPadding,
        )
        usbCard.setPadding(
            cardHorizontalPadding,
            cardVerticalPadding,
            cardHorizontalPadding,
            cardVerticalPadding,
        )
        if (ultraWide720) {
            listOf(usbCard, statusCard).forEach { card ->
                card.background =
                    hostRoundedBackground(context, palette.surface, 24, palette.outline)
            }
        } else {
            listOf(usbCard, statusCard).forEach { card ->
                card.background =
                    hostRoundedBackground(context, palette.surface, 16, palette.outline)
            }
        }
        (usbStatus.layoutParams as LinearLayout.LayoutParams).topMargin =
            context.dp(if (ultraWide720) 22 else 10)
        (stage.layoutParams as LinearLayout.LayoutParams).topMargin =
            context.dp(if (ultraWide720) 22 else 10)
        (usbDescription.layoutParams as LinearLayout.LayoutParams).topMargin =
            context.dp(if (ultraWide720) 14 else 8)
        latestState?.let(::updateStatusChrome)
        help.visibility =
            if (wide && compact) View.GONE else View.VISIBLE
        protocolRow.layoutParams = LinearLayout.LayoutParams(
            if (protocolInToolbar) {
                ViewGroup.LayoutParams.WRAP_CONTENT
            } else {
                ViewGroup.LayoutParams.MATCH_PARENT
            },
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        protocolRow.minimumHeight = context.dp(
            if (protocolInToolbar) TOOLBAR_PROTOCOL_HEIGHT_DP else TOUCH_TARGET_MIN_DP,
        )
        protocolDropdown.layoutParams =
            if (ultraWide720) {
                LinearLayout.LayoutParams(context.dp(480), context.dp(56))
            } else if (protocolInToolbar) {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    context.dp(TOOLBAR_PROTOCOL_HEIGHT_DP),
                )
            } else {
                LinearLayout.LayoutParams(
                    0,
                    context.dp(if (compact) TOUCH_TARGET_MIN_DP else 50),
                    1f,
                )
            }
        primaryButton.layoutParams = (primaryButton.layoutParams as LinearLayout.LayoutParams)
            .apply {
                this.height = context.dp(if (wide && compact) 38 else if (compact) 44 else 52)
                topMargin = context.dp(if (wide && compact) 8 else 16)
            }
        disconnectButton.layoutParams =
            (disconnectButton.layoutParams as LinearLayout.LayoutParams)
                .apply {
                    width = if (ultraWide720) {
                        context.dp(240)
                    } else {
                        ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    this.height =
                        context.dp(if (wide && compact) 38 else if (compact) 42 else 50)
                    topMargin = context.dp(if (wide && compact) 6 else 10)
                }
        (protocolBar.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            params.weight = if (ultraWide720 || protocolInToolbar) 0f else 1f
            params.width = if (ultraWide720 || protocolInToolbar) {
                ViewGroup.LayoutParams.WRAP_CONTENT
            } else {
                params.width
            }
            params.marginStart = if (ultraWide720) 0 else context.dp(12)
            params.topMargin = 0
            protocolBar.layoutParams = params
        }
        (body.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.topMargin = context.dp(if (wide && compact) 6 else 14)
            body.layoutParams = params
        }
        // Keep status at the top and device selection and actions together at the bottom.
        usbActionSpacer.layoutParams = fillerSpace(enabled = ultraWide720)
        wirelessActionSpacer.layoutParams = fillerSpace(enabled = ultraWide720)
        if (ultraWide720) {
            body.layoutParams = matchWidth(topMarginDp = ULTRA_WIDE_PATH_TOP_MARGIN_DP)
            usbCard.gravity = Gravity.TOP
            statusCard.gravity = Gravity.TOP
            statusCard.minimumHeight = 0
            body.addView(
                statusCard,
                weightedCard().apply { height = widePathHeight },
            )
            widePathDivider.visibility = View.GONE
            body.addView(
                usbCard,
                weightedCard(startMargin = 24).apply { height = widePathHeight },
            )
            (usbWaiting.layoutParams as? LinearLayout.LayoutParams)?.apply {
                height = context.dp(56)
                topMargin = context.dp(24)
                gravity = Gravity.START
            }
            // Keep each path's explanation next to its state, before the action.
            statusCard.removeView(help)
            statusCard.addView(
                help,
                statusCard.indexOfChild(stage) + 1,
                matchWidth(topMarginDp = 14),
            )
        } else if (wide) {
            (usbWaiting.layoutParams as? LinearLayout.LayoutParams)?.apply {
                height = context.dp(TOUCH_TARGET_MIN_DP)
                topMargin = context.dp(12)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            statusCard.minimumHeight = 0
            // Two paths of identical shape: both fill the row so their outlines always match.
            body.layoutParams = (body.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            usbCard.gravity = Gravity.TOP
            statusCard.gravity = Gravity.TOP
            body.addView(usbCard, weightedCard(endMargin = 12, fillHeight = true))
            body.addView(statusCard, weightedCard(startMargin = 12, fillHeight = true))
        } else {
            (usbWaiting.layoutParams as? LinearLayout.LayoutParams)?.apply {
                height = context.dp(TOUCH_TARGET_MIN_DP)
                topMargin = context.dp(12)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            statusCard.minimumHeight = 0
            usbCard.gravity = Gravity.TOP
            statusCard.gravity = Gravity.TOP
            body.layoutParams = (body.layoutParams as LinearLayout.LayoutParams).apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            body.addView(usbCard, matchWidth())
            body.addView(statusCard, matchWidth(topMarginDp = 14))
        }
        relayoutProtocolChoices()
        latestModel?.let(::bindProtocolSelector)
        latestState?.let { state ->
            render(state)
        }
        relayoutCandidateSelection()
        stage.maxWidth = externalStageMaxWidth
        help.maxWidth = externalStageMaxWidth
    }

    /**
     * Places the toolbar and the two paths.
     *
     * There is one structure for every window: brand, protocol choice and settings share a toolbar
     * row, and the two symmetric paths fill the rest. A separate left rail existed only for wide
     * windows and made them look like a different screen.
     */
    private fun placeHomeStructure() {
        listOf(
            header,
            protocolShelf,
            body,
            railSettingsAction,
            wideToolbar,
        ).forEach { child ->
            (child.parent as? ViewGroup)?.removeView(child)
        }
        (settingsButton.parent as? ViewGroup)?.removeView(settingsButton)
        (wirelessPrompt.parent as? ViewGroup)?.removeView(wirelessPrompt)
        navigationPane.removeAllViews()
        wideToolbar.removeAllViews()
        content.removeAllViews()
        headerSpacer.visibility = if (ultraWide720Layout) View.GONE else View.VISIBLE
        protocolInToolbar = false
        if (ultraWide720Layout) {
            content.orientation = LinearLayout.VERTICAL
            wideToolbar.addView(
                header,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START or Gravity.CENTER_VERTICAL,
                ),
            )
            wideToolbar.addView(
                protocolShelf,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
            railSettingsAction.addView(
                settingsButton,
                0,
                LinearLayout.LayoutParams(context.dp(48), context.dp(48)),
            )
            wideToolbar.addView(
                railSettingsAction,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    context.dp(56),
                    Gravity.END or Gravity.CENTER_VERTICAL,
                ),
            )
            content.addView(wideToolbar, matchWidth(minHeightDp = ULTRA_WIDE_TOOLBAR_HEIGHT_DP))
            content.addView(body, matchWidth(topMarginDp = ULTRA_WIDE_PATH_TOP_MARGIN_DP))
            statusCard.addView(wirelessPrompt, matchWidth(topMarginDp = 14))
        } else {
            content.orientation = LinearLayout.VERTICAL
            // The protocol choice is part of the toolbar, exactly like the head-unit toolbar:
            // brand | protocol | settings on one line. Giving it its own row cost ~58dp, which is
            // what pushed the wireless action below the fold on a 640x360dp landscape.
            protocolInToolbar = true
            headerSpacer.visibility = View.GONE
            header.addView(
                protocolShelf,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    marginEnd = context.dp(6)
                },
            )
            header.addView(
                settingsButton,
                LinearLayout.LayoutParams(
                    context.dp(if (compactLayout) 44 else 48),
                    context.dp(if (compactLayout) 44 else 48),
                ),
            )
            content.addView(header, matchWidth())
            content.addView(body, matchWidth(topMarginDp = 12))
            statusCard.addView(
                wirelessPrompt,
                statusCard.indexOfChild(identity).coerceAtLeast(0),
                matchWidth(topMarginDp = 14),
            )
        }
    }

    private fun updateStatusChrome(state: HostUiState) {
        val visible =
            !wideLayout && state.connection.phase != HostConnectionPhase.IDLE
        statusEyebrow.visibility = if (visible) View.VISIBLE else View.GONE
        identity.visibility = if (visible) View.VISIBLE else View.GONE
        (wirelessHeader.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.topMargin = context.dp(if (visible) 8 else 0)
            wirelessHeader.layoutParams = params
        }
    }

    private fun placeWirelessActions(idle: Boolean) {
        if (ultraWide720Layout) {
            listOf(deviceLabel, deviceColumn, primaryButton, pairButton, wideActions, help).forEach {
                (it.parent as? ViewGroup)?.removeView(it)
            }
            idleWirelessActions.removeAllViews()
            val start = statusCard.indexOfChild(stage) + 1
            statusCard.addView(help, start, matchWidth(topMarginDp = 14))
            deviceLabel.visibility = View.GONE
            wideActions.addView(pairButton, primaryActionLayout(0))
            wideActions.addView(primaryButton, primaryActionLayout(0).apply {
                marginStart = if (pairButton.visibility == View.VISIBLE) context.dp(16) else 0
                if (pairButton.visibility == View.VISIBLE) width = context.dp(180)
            })
            val actionStart = statusCard.indexOfChild(wirelessActionSpacer) + 1
            statusCard.addView(deviceColumn, actionStart, matchWidth())
            statusCard.addView(
                wideActions,
                actionStart + 1,
                matchWidth(topMarginDp = if (deviceColumn.visibility == View.VISIBLE) 12 else 0),
            )
            return
        }
        (pairButton.parent as? ViewGroup)?.removeView(pairButton)
        (wideActions.parent as? ViewGroup)?.removeView(wideActions)
        val target = if (idle) idleWirelessActions else statusCard
        listOf(deviceLabel, deviceColumn, primaryButton).forEach {
            (it.parent as? ViewGroup)?.removeView(it)
        }
        idleWirelessActions.removeAllViews()
        if (idle) {
            deviceLabel.visibility = View.GONE
            idleWirelessActions.addView(deviceColumn, matchWidth(topMarginDp = 8))
            idleWirelessActions.addView(
                primaryButton,
                idlePrimaryActionLayout(topMarginDp = if (ultraWide720Layout) 24 else 12),
            )
            val spacerIndex = statusCard.indexOfChild(wirelessActionSpacer)
            val actionsIndex = statusCard.indexOfChild(idleWirelessActions)
            if (actionsIndex in 0..spacerIndex) {
                statusCard.removeView(idleWirelessActions)
                statusCard.addView(
                    idleWirelessActions,
                    statusCard.indexOfChild(wirelessActionSpacer) + 1,
                    matchWidth(),
                )
            }
        } else {
            val insertionIndex = target.indexOfChild(wirelessActionSpacer).coerceAtLeast(0)
            target.addView(deviceLabel, insertionIndex, matchWidth(topMarginDp = 14))
            target.addView(deviceColumn, insertionIndex + 1, matchWidth(topMarginDp = 8))
            target.addView(
                primaryButton,
                insertionIndex + 2,
                centredActionLayout(topMarginDp = if (ultraWide720Layout) 24 else 16),
            )
        }
        if (!ultraWide720Layout) {
            // Restore the original compact flow after leaving the wide toolbar layout.
            statusCard.removeView(help)
            val anchor = if (idle) idleWirelessActions else primaryButton
            statusCard.addView(
                help,
                statusCard.indexOfChild(anchor) + 1,
                matchWidth(topMarginDp = 14),
            )
        }
    }

    /**
     * A single primary action for an active or failed attempt.
     *
     * Retry, disconnect and return are one control class, so they share the centred, content-sized
     * presentation of the idle connect action rather than stretching across the card.
     */
    private fun centredActionLayout(topMarginDp: Int): LinearLayout.LayoutParams =
        if (ultraWide720Layout) {
            primaryActionLayout(topMarginDp)
        } else {
            LinearLayout.LayoutParams(
                context.dp(if (compactLayout) 220 else 260),
                context.dp(if (wideLayout && compactLayout) 44 else 52),
            ).apply {
                this.topMargin = context.dp(topMarginDp)
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }

    /**
     * The idle "connect" action.
     *
     * It is a content-sized button centred in the path card: a full-width bar would read as a
     * different control class from the head-unit action row, and centring keeps it visually
     * attached to the device selector above it.
     */
    private fun idlePrimaryActionLayout(topMarginDp: Int): LinearLayout.LayoutParams {
        if (ultraWide720Layout) return primaryActionLayout(topMarginDp)
        val widthDp = when {
            compactLayout -> 156
            wideLayout -> 184
            else -> 200
        }
        val heightDp = when {
            wideLayout && compactLayout -> 40
            compactLayout -> 44
            else -> 52
        }
        return LinearLayout.LayoutParams(context.dp(widthDp), context.dp(heightDp)).apply {
            topMargin = context.dp(topMarginDp)
            gravity = Gravity.CENTER_HORIZONTAL
        }
    }

    private fun primaryActionLayout(topMarginDp: Int): LinearLayout.LayoutParams =
        if (ultraWide720Layout) {
            LinearLayout.LayoutParams(
                context.dp(ULTRA_WIDE_PRIMARY_ACTION_WIDTH_DP),
                context.dp(68),
            ).apply {
                topMargin = context.dp(topMarginDp)
                gravity = Gravity.START
            }
        } else {
            matchWidth(topMarginDp = topMarginDp, minHeightDp = 52)
        }

    private fun relayoutProtocolChoices() {
        protocolRow.orientation =
            if (protocolRailLayout) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (index in 0 until protocolRow.childCount) {
            val button = protocolRow.getChildAt(index) as Button
            button.isSingleLine = protocolInToolbar
            button.maxLines = if (protocolInToolbar) 1 else 2
            val padding = context.dp(if (protocolInToolbar) 6 else 16)
            button.setPadding(padding, 0, padding, 0)
            button.layoutParams =
                if (protocolRailLayout) {
                    matchWidth(
                        topMarginDp = if (index == 0) 0 else 2,
                        minHeightDp = TOUCH_TARGET_MIN_DP,
                    )
                } else if (protocolInToolbar) {
                    // A chip inside the toolbar: content-sized, one line, never full width.
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        context.dp(TOOLBAR_PROTOCOL_HEIGHT_DP),
                    ).apply {
                        marginStart = context.dp(if (index == 0) 0 else 4)
                    }
                } else if (wideLayout) {
                    LinearLayout.LayoutParams(
                        context.dp(
                            if (ultraWide720Layout) {
                                168
                            } else if (compactLayout) {
                                COMPACT_PROTOCOL_CHOICE_WIDTH_DP
                            } else {
                                WIDE_PROTOCOL_CHOICE_WIDTH_DP
                            },
                        ),
                        context.dp(
                            if (ultraWide720Layout) 52 else TOUCH_TARGET_MIN_DP,
                        ),
                    ).apply {
                        marginStart = context.dp(if (index == 0) 0 else 2)
                    }
                } else {
                    weightedChoice(
                        startMargin = if (index == 0) 0 else 10,
                        heightDp = if (compactLayout) TOUCH_TARGET_MIN_DP else 50,
                    )
                }
        }
    }

    private fun relayoutCandidateSelection() {
        if (!wideLayout || !compactLayout) return
        for (index in 0 until deviceColumn.childCount) {
            deviceColumn.getChildAt(index).layoutParams =
                matchWidth(minHeightDp = 38)
        }
    }

    private fun homeCard(): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = hostRoundedBackground(
                context = context,
                color = palette.surface,
                radiusDp = 16,
                strokeColor = palette.outline,
            )
        }

    private fun homeChoiceRow(): LinearLayout =
        LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    private fun homeLabel(resource: Int): TextView =
        homeText(
            context.getString(resource),
            sizeSp = 13f,
            color = palette.secondaryText,
            bold = true,
        )

    private fun homePathHeader(
        iconResource: Int,
        title: TextView,
    ): LinearLayout {
        val icon = ImageView(context).apply {
            setImageResource(iconResource)
            imageTintList = ColorStateList.valueOf(palette.accent)
            contentDescription = null
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
            addView(
                title,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = context.dp(10) },
            )
        }
    }

    private fun homeChoiceButton(label: String, onClick: () -> Unit): Button =
        hostSettingsActionButton(
            context = context,
            text = label,
            palette = palette,
            onClick = onClick,
        ).apply {
            minWidth = 0
            minHeight = context.dp(48)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun homeActionButton(
        text: String,
        emphasized: Boolean,
        onClick: () -> Unit,
    ): Button =
        hostSettingsActionButton(
            context = context,
            text = text,
            palette = palette,
            onClick = onClick,
        ).apply {
            minHeight = context.dp(52)
            setTextColor(if (emphasized) palette.buttonText else palette.primaryText)
            background = hostSettingsStateBackground(
                context = context,
                normalColor = if (emphasized) palette.accent else Color.TRANSPARENT,
                focusedColor = palette.accentSurface,
                outlineColor = if (emphasized) palette.accent else palette.outline,
                radiusDp = 12,
            )
        }

    private fun homeText(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun weightedChoice(
        startMargin: Int = 0,
        heightDp: Int = 50,
    ): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, context.dp(heightDp), 1f).apply {
            marginStart = context.dp(startMargin)
        }

    private fun weightedCard(
        startMargin: Int = 0,
        endMargin: Int = 0,
        fillHeight: Boolean = false,
    ): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            0,
            if (fillHeight) {
                ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            },
            1f,
        ).apply {
            marginStart = context.dp(startMargin)
            marginEnd = context.dp(endMargin)
        }

    /**
     * A spacer that only takes up height when its card has room to spare.
     *
     * Inside a wrap-content card the weight resolves to zero, so the same spacer keeps the
     * stacked layout compact while pinning actions to the bottom of a filled card.
     */
    private fun fillerSpace(enabled: Boolean): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            if (enabled) 1f else 0f,
        )

    private fun matchWidth(
        topMarginDp: Int = 0,
        bottomMarginDp: Int = 0,
        minHeightDp: Int = 0,
    ): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = context.dp(topMarginDp)
            bottomMargin = context.dp(bottomMarginDp)
            if (minHeightDp > 0) height = context.dp(minHeightDp)
        }

    private fun matchParent(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )

    private companion object {
        const val COMPACT_PROTOCOL_CHOICE_WIDTH_DP = 140
        const val WIDE_PROTOCOL_CHOICE_WIDTH_DP = 156
        const val PROTOCOL_RAIL_VIEWPORT_MIN_WIDTH_DP = 720f
        const val PROTOCOL_RAIL_MIN_ASPECT_RATIO = 2f
        const val PROTOCOL_RAIL_WIDTH_FRACTION = 0.18f
        const val PROTOCOL_RAIL_MIN_WIDTH_DP = 144
        const val PROTOCOL_RAIL_MAX_WIDTH_DP = 168
        const val ULTRA_WIDE_TOOLBAR_HEIGHT_DP = 64
        const val ULTRA_WIDE_PATH_TOP_MARGIN_DP = 16
        const val ULTRA_WIDE_PRIMARY_ACTION_WIDTH_DP = 260
        /** Below this width a landscape window cannot place two readable paths side by side. */
        const val SIDE_BY_SIDE_MIN_WIDTH_DP = 600f
        /** Protocol chip height when it sits inside the toolbar instead of owning a row. */
        const val TOOLBAR_PROTOCOL_HEIGHT_DP = 34
        const val TOOLBAR_TWO_CHIPS_MIN_WIDTH_DP = 350f
    }
}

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
        imageMatrix = Matrix().apply {
            setTranslate(
                (width - image.intrinsicWidth) / 2f,
                (height - image.intrinsicHeight) / 2f,
            )
        }
    }
}

internal const val HOST_PROTOCOL_SELECTOR_TAG = "host_protocol_selector"
internal const val HOST_WIRED_PATH_CARD_TAG = "host_wired_path_card"
internal const val HOST_WIRELESS_PATH_CARD_TAG = "host_wireless_path_card"
