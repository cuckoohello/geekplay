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

class HostConnectionHomeUi(
    private val context: Context,
    productDisplayName: String,
    private val palette: HostSettingsPalette,
    onOpenSettings: () -> Unit,
    private val onRetryConnection: () -> Unit,
    private val onConnectionCommand: (HostConnectionCommand) -> Unit,
) : HostWaitingUi {
    override val view = FrameLayout(context).apply {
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
    private val usbFlexibleSpace = View(context)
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
    private val wirelessFlexibleSpace = View(context)
    private val idleWirelessActions = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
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

    private var latestState: HostUiState? = null
    private var latestModel: HostConnectionHomeModel? = null
    private var lastLayoutKey: String? = null
    private var externalStageMaxWidth = Int.MAX_VALUE
    private var wideLayout = false
    private var compactLayout = false
    private var protocolRailLayout = false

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
        usbCard.addView(usbFlexibleSpace, flexibleSpace(enabled = false))
        usbCard.addView(usbDescription, matchWidth(topMarginDp = 8))

        statusCard.addView(statusEyebrow)
        statusCard.addView(wirelessHeader, matchWidth(topMarginDp = 8))
        statusCard.addView(stage, matchWidth(topMarginDp = 10))
        statusCard.addView(deviceLabel, matchWidth(topMarginDp = 14))
        statusCard.addView(deviceColumn, matchWidth(topMarginDp = 8))
        statusCard.addView(wirelessFlexibleSpace, flexibleSpace(enabled = false))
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
        view.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            updateResponsiveLayout(right - left, bottom - top)
        }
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
            disconnectButton.visibility = View.GONE
            clearCandidateButtons()
            clearProtocolButtons()
            protocolShelf.visibility = View.GONE
            usbCard.visibility = View.GONE
            return
        }
        latestModel = model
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
        identity.text = model.identityLabel
        updateStatusChrome(state)
        stage.text = model.stage?.resolve(context)
            ?: state.connection.status
        help.text = model.help.resolve(context)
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
        primaryButton.visibility = View.VISIBLE
        primaryButton.alpha = if (model.primaryEnabled) 1f else 0.42f
        disconnectButton.visibility = if (model.showDisconnect) View.VISIBLE else View.GONE
        val useWirelessPrompt = protocolRailLayout
        wirelessPrompt.visibility = if (useWirelessPrompt) View.VISIBLE else View.GONE
        help.visibility = when {
            useWirelessPrompt -> View.GONE
            wideLayout && compactLayout && !protocolRailLayout -> View.GONE
            else -> View.VISIBLE
        }

        renderProtocols(model)
        renderCandidates(model)
        placeWirelessActions(state.connection.phase == HostConnectionPhase.IDLE)
        usbCard.alpha = if (model.usbEnabled) 1f else 0.72f
        usbCard.visibility = View.VISIBLE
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
            HostConnectionPrimaryAction.UNAVAILABLE -> Unit
            HostConnectionPrimaryAction.RETRY -> onRetryConnection()
            HostConnectionPrimaryAction.RETURN_TO_PROJECTION ->
                onConnectionCommand(HostConnectionCommand.ReturnToProjection)
            HostConnectionPrimaryAction.WAIT -> Unit
        }
    }

    private fun renderCandidates(model: HostConnectionHomeModel) {
        deviceLabel.visibility = View.GONE
        deviceColumn.visibility = if (model.candidateSelectionVisible) View.VISIBLE else View.GONE
        if (!model.candidateSelectionVisible) {
            clearCandidateButtons()
            return
        }
        if (model.candidates.isEmpty()) {
            clearCandidateButtons()
            deviceColumn.addView(
                homeText(
                    context.getString(R.string.host_ui_no_wireless_devices),
                    sizeSp = 14f,
                    color = palette.secondaryText,
                ),
                matchWidth(),
            )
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
        val useDropdown = usesProtocolDropdown(model.protocolChoices.size)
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
        val wide = viewWidth > viewHeight && widthDp >= 680f
        val protocolRail =
            wide &&
                widthDp >= PROTOCOL_RAIL_VIEWPORT_MIN_WIDTH_DP &&
                widthDp / heightDp >= PROTOCOL_RAIL_MIN_ASPECT_RATIO
        val compact = widthDp <= 480f || heightDp <= 440f
        val layoutKey = "$wide:$compact:$protocolRail"
        if (lastLayoutKey == layoutKey) return
        lastLayoutKey = layoutKey
        wideLayout = wide
        compactLayout = compact
        protocolRailLayout = protocolRail

        val logoSize = context.dp(if (compact) 28 else 36)
        logo.layoutParams = LinearLayout.LayoutParams(logoSize, logoSize)
        brand.textSize = if (compact) 18f else 21f
        settingsButton.layoutParams =
            LinearLayout.LayoutParams(
                context.dp(if (compact) 44 else 48),
                context.dp(if (compact) 44 else 48),
            )
        stage.textSize = if (compact) 16f else 24f
        stage.maxLines = if (compact) 2 else 3
        help.textSize = if (compact) 14f else 16f
        usbTitle.textSize = if (compact) 17f else 22f
        usbStatus.textSize = if (compact) 16f else 18f
        wirelessTitle.textSize = if (compact) 17f else 22f
        val horizontalPadding = context.dp(if (compact) 12 else 28)
        val verticalPadding = context.dp(if (compact) 4 else 20)
        content.setPadding(
            horizontalPadding,
            verticalPadding,
            horizontalPadding,
            verticalPadding,
        )
        placeHomeStructure(
            protocolRail = protocolRail,
            viewWidth = viewWidth,
        )
        body.removeAllViews()
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        body.gravity = Gravity.TOP
        val cardHorizontalPadding =
            context.dp(
                when {
                    protocolRail && compact -> 14
                    compact -> 10
                    else -> 24
                },
            )
        val cardVerticalPadding =
            context.dp(
                when {
                    protocolRail && compact -> 16
                    compact -> 10
                    else -> 24
                },
            )
        protocolShelf.orientation =
            if (protocolRail) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        protocolShelf.gravity =
            if (protocolRail) Gravity.START else Gravity.CENTER_VERTICAL
        protocolCaption.visibility = View.VISIBLE
        protocolBar.setPadding(0, 0, 0, 0)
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
        latestState?.let(::updateStatusChrome)
        help.visibility =
            if (wide && compact && !protocolRail) View.GONE else View.VISIBLE
        protocolRow.layoutParams = LinearLayout.LayoutParams(
            if (protocolRail) {
                ViewGroup.LayoutParams.MATCH_PARENT
            } else if (wide) {
                ViewGroup.LayoutParams.WRAP_CONTENT
            } else {
                ViewGroup.LayoutParams.MATCH_PARENT
            },
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        protocolRow.minimumHeight = context.dp(if (compact) 36 else 48)
        protocolDropdown.layoutParams =
            if (protocolRail) {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(if (compact) 36 else 44),
                )
            } else if (wide && compact) {
                LinearLayout.LayoutParams(
                    minOf(context.dp(300), (viewWidth * 0.45f).toInt()),
                    context.dp(36),
                )
            } else {
                LinearLayout.LayoutParams(
                    0,
                    context.dp(if (compact) 36 else 44),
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
                    this.height = context.dp(if (wide && compact) 38 else if (compact) 42 else 50)
                    topMargin = context.dp(if (wide && compact) 6 else 10)
                }
        (protocolBar.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.width =
                if (protocolRail) ViewGroup.LayoutParams.MATCH_PARENT else params.width
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            params.weight = if (protocolRail) 0f else 1f
            params.marginStart = if (protocolRail) 0 else context.dp(12)
            params.topMargin = if (protocolRail) context.dp(10) else 0
            protocolBar.layoutParams = params
        }
        (body.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
            params.topMargin =
                if (protocolRail) 0 else context.dp(if (wide && compact) 6 else 14)
            body.layoutParams = params
        }
        usbFlexibleSpace.visibility = View.GONE
        wirelessFlexibleSpace.visibility = View.GONE
        usbFlexibleSpace.layoutParams = flexibleSpace(enabled = false)
        wirelessFlexibleSpace.layoutParams = flexibleSpace(enabled = false)
        if (wide) {
            body.layoutParams = (body.layoutParams as LinearLayout.LayoutParams).apply {
                height =
                    if (protocolRail) {
                        ViewGroup.LayoutParams.MATCH_PARENT
                    } else {
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    }
            }
            usbCard.gravity = Gravity.TOP
            statusCard.gravity = Gravity.TOP
            body.addView(
                usbCard,
                weightedCard(
                    endMargin = 12,
                    fillHeight = protocolRail,
                ),
            )
            body.addView(
                statusCard,
                weightedCard(
                    startMargin = 12,
                    fillHeight = protocolRail,
                ),
            )
        } else {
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
        relayoutCandidateSelection()
        stage.maxWidth = externalStageMaxWidth
        help.maxWidth = externalStageMaxWidth
    }

    private fun placeHomeStructure(
        protocolRail: Boolean,
        viewWidth: Int,
    ) {
        listOf(
            header,
            protocolShelf,
            body,
            railSettingsAction,
        ).forEach { child ->
            (child.parent as? ViewGroup)?.removeView(child)
        }
        (settingsButton.parent as? ViewGroup)?.removeView(settingsButton)
        (wirelessPrompt.parent as? ViewGroup)?.removeView(wirelessPrompt)
        navigationPane.removeAllViews()
        content.removeAllViews()
        if (protocolRail) {
            content.orientation = LinearLayout.HORIZONTAL
            navigationPane.addView(header, matchWidth())
            navigationPane.addView(protocolShelf, matchWidth(topMarginDp = 24))
            navigationPane.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
            railSettingsAction.addView(
                settingsButton,
                0,
                LinearLayout.LayoutParams(context.dp(48), context.dp(48)),
            )
            navigationPane.addView(
                railSettingsAction,
                matchWidth().apply { height = context.dp(48) },
            )
            val railWidth =
                (viewWidth * PROTOCOL_RAIL_WIDTH_FRACTION)
                    .toInt()
                    .coerceIn(
                        context.dp(PROTOCOL_RAIL_MIN_WIDTH_DP),
                        context.dp(PROTOCOL_RAIL_MAX_WIDTH_DP),
                    )
            content.addView(
                navigationPane,
                LinearLayout.LayoutParams(
                    railWidth,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ).apply { marginEnd = context.dp(16) },
            )
            content.addView(
                body,
                LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f,
                ),
            )
            statusCard.addView(
                wirelessPrompt,
                statusCard.indexOfChild(identity).coerceAtLeast(0),
                matchWidth(topMarginDp = 14),
            )
        } else {
            content.orientation = LinearLayout.VERTICAL
            header.addView(
                settingsButton,
                LinearLayout.LayoutParams(
                    context.dp(if (compactLayout) 44 else 48),
                    context.dp(if (compactLayout) 44 else 48),
                ),
            )
            content.addView(header, matchWidth())
            content.addView(protocolShelf, matchWidth(topMarginDp = 8))
            content.addView(body, matchWidth(topMarginDp = 14))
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
                matchWidth(topMarginDp = 12, minHeightDp = 52),
            )
            val spacerIndex = statusCard.indexOfChild(wirelessFlexibleSpace)
            if (statusCard.indexOfChild(idleWirelessActions) > spacerIndex) {
                statusCard.removeView(idleWirelessActions)
                statusCard.addView(
                    idleWirelessActions,
                    spacerIndex,
                    matchWidth(),
                )
            }
        } else {
            val insertionIndex = target.indexOfChild(wirelessFlexibleSpace).coerceAtLeast(0)
            target.addView(deviceLabel, insertionIndex, matchWidth(topMarginDp = 14))
            target.addView(deviceColumn, insertionIndex + 1, matchWidth(topMarginDp = 8))
            target.addView(
                primaryButton,
                insertionIndex + 2,
                matchWidth(topMarginDp = 16, minHeightDp = 52),
            )
        }
    }

    private fun relayoutProtocolChoices() {
        protocolRow.orientation =
            if (protocolRailLayout) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (index in 0 until protocolRow.childCount) {
            protocolRow.getChildAt(index).layoutParams =
                if (protocolRailLayout) {
                    matchWidth(
                        topMarginDp = if (index == 0) 0 else 2,
                        minHeightDp = if (compactLayout) 36 else 44,
                    )
                } else if (wideLayout) {
                    LinearLayout.LayoutParams(
                        context.dp(
                            if (compactLayout) {
                                COMPACT_PROTOCOL_CHOICE_WIDTH_DP
                            } else {
                                WIDE_PROTOCOL_CHOICE_WIDTH_DP
                            },
                        ),
                        context.dp(if (compactLayout) 36 else 44),
                    ).apply {
                        marginStart = context.dp(if (index == 0) 0 else 2)
                    }
                } else {
                    weightedChoice(
                        startMargin = if (index == 0) 0 else 10,
                        heightDp = if (compactLayout) 36 else 50,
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

    private fun flexibleSpace(enabled: Boolean): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            if (enabled) 0 else 0,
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
