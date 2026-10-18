package com.geekplay.ui.xcertplay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionInitiation
import com.geekplay.ui.host.BaseHostUiShell
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionCapability
import com.geekplay.ui.host.HostConnectionHomeModel
import com.geekplay.ui.host.HostConnectionHomeResolver
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionPrimaryAction
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostUiState
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostWaitingUi
import com.geekplay.ui.host.R
import com.geekplay.ui.host.bindHostCandidateDropdown
import com.geekplay.ui.host.bindHostProtocolDropdown
import com.geekplay.ui.host.dp
import com.geekplay.ui.host.hostCandidateDropdown
import com.geekplay.ui.host.hostSettingsStateBackground

fun xcertPlayHostPalette(): HostSettingsPalette =
    HostSettingsPalette(
        background = 0xFF0C1013.toInt(),
        surface = 0xFF12171B.toInt(),
        surfaceElevated = 0xFF242A2F.toInt(),
        navigation = 0xFF181E22.toInt(),
        toolbar = 0xFF0C1013.toInt(),
        primaryText = Color.WHITE,
        secondaryText = 0xFFAAB4BE.toInt(),
        accent = 0xFF7FCD9A.toInt(),
        accentTrack = 0xFF4E8F66.toInt(),
        accentSurface = 0xFF244A32.toInt(),
        accentSurfaceText = 0xFFC6F7D5.toInt(),
        outline = 0xFF716C74.toInt(),
        inactiveTrack = 0xFF404A50.toInt(),
        buttonText = 0xFF0C1013.toInt(),
        danger = 0xFFFFB4AB.toInt(),
        warning = 0xFFFFB77D.toInt(),
        success = 0xFF7DDA9B.toInt(),
    )

class XcertPlayHostUiShell(
    context: Context,
    settingsView: HostSettingsView,
    callbacks: HostUiCallbacks,
    palette: HostSettingsPalette,
    videoOutput: HostVideoOutput,
) : BaseHostUiShell(
    context = context,
    settingsUi = settingsView,
    callbacks = callbacks,
    waitingUi = XcertPlayWaitingUi(
        context = context,
        palette = palette,
        onOpenSettings = callbacks.onOpenSettings,
        onRetryConnection = callbacks.onRetryConnection,
        onConnectionCommand = callbacks.commands.connection,
    ),
    palette = palette,
    videoOutput = videoOutput,
)

class XcertPlayWaitingUi(
    private val context: Context,
    palette: HostSettingsPalette = xcertPlayHostPalette(),
    onOpenSettings: () -> Unit,
    onRetryConnection: () -> Unit = {},
    onConnectionCommand: (HostConnectionCommand) -> Unit = {},
) : HostWaitingUi by XcertPlayConnectionHomeUi(
    context = context,
    palette = palette,
    onOpenSettings = onOpenSettings,
    onRetryConnection = onRetryConnection,
    onConnectionCommand = onConnectionCommand,
)

/**
 * XcertPlay's own connection presentation. It shares only the pure home model and commands with
 * GeekPlay; its hierarchy, navigation and visual language remain independently implemented.
 */
private class XcertPlayConnectionHomeUi(
    private val context: Context,
    private val palette: HostSettingsPalette,
    private val onOpenSettings: () -> Unit,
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
        setPadding(context.dp(28), context.dp(24), context.dp(28), context.dp(24))
    }
    private val masthead = TextView(context).apply {
        text = "XcertPlay"
        setTextColor(palette.primaryText)
        textSize = 25f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        includeFontPadding = false
        letterSpacing = 0.08f
    }
    private val settings = action("SETTINGS", emphasized = false) { onOpenSettings() }.apply {
        contentDescription = context.getString(R.string.host_ui_open_connection_settings)
    }
    private val statusBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val connectionPaths = LinearLayout(context).apply {
        gravity = Gravity.TOP
    }
    private val wiredPath = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(18), context.dp(18), context.dp(18), context.dp(18))
        background = panelBackground(palette.surface, palette.outline)
    }
    private val wirelessPath = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(18), context.dp(18), context.dp(18), context.dp(18))
        background = panelBackground(palette.surface, palette.outline)
    }
    private val status = TextView(context).apply {
        setTextColor(palette.secondaryText)
        textSize = 13f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }
    private val rule = View(context).apply { setBackgroundColor(palette.accent) }
    private val prompt = TextView(context).apply {
        setTextColor(palette.primaryText)
        textSize = 28f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        includeFontPadding = false
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val help = TextView(context).apply {
        setTextColor(palette.secondaryText)
        textSize = 15f
        includeFontPadding = false
        maxLines = 4
    }
    private val protocolTitle = sectionTitle(R.string.host_ui_choose_projection_protocol)
    private val protocolColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val protocolDropdown = com.geekplay.ui.host.hostProtocolDropdown(
        context = context,
        palette = palette,
    ).apply { visibility = View.GONE }
    private val deviceTitle = sectionTitle(R.string.host_ui_choose_wireless_device)
    private val deviceColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private val usbTitle = sectionTitle(R.string.host_ui_wired_connection).apply {
        contentDescription = context.getString(R.string.host_ui_wired_connection)
    }
    private val wirelessTitle = sectionTitle(R.string.host_ui_wireless_connection).apply {
        contentDescription = context.getString(R.string.host_ui_wireless_connection)
    }
    private val usbDescription = TextView(context).apply {
        setTextColor(palette.secondaryText)
        textSize = 14f
        includeFontPadding = false
    }
    private val primary = action("", emphasized = true) { performPrimaryAction() }
    private val disconnect = action(
        context.getString(R.string.host_settings_disconnect).uppercase(),
        emphasized = false,
    ) {
        onConnectionCommand(HostConnectionCommand.Disconnect)
    }
    private var latestState: HostUiState? = null
    private var latestModel: HostConnectionHomeModel? = null
    private var wideLayout = false
    private var compactLayout = false

    init {
        statusBar.addView(masthead, LinearLayout.LayoutParams(0, wrap(), 1f))
        statusBar.addView(settings, LinearLayout.LayoutParams(wrap(), context.dp(42)))
        content.addView(statusBar, match())
        content.addView(rule, LinearLayout.LayoutParams(context.dp(52), context.dp(3)).apply {
            topMargin = context.dp(18)
        })
        content.addView(protocolTitle, match(top = 26))
        content.addView(protocolColumn, match(top = 8))
        content.addView(protocolDropdown, match(top = 8, minHeight = 42))
        wiredPath.addView(usbTitle, match())
        wiredPath.addView(usbDescription, match(top = 7))
        wirelessPath.addView(wirelessTitle, match())
        wirelessPath.addView(status, match(top = 7))
        wirelessPath.addView(prompt, match(top = 8))
        wirelessPath.addView(help, match(top = 10))
        wirelessPath.addView(deviceTitle, match(top = 18))
        wirelessPath.addView(deviceColumn, match(top = 8))
        wirelessPath.addView(primary, match(top = 18, minHeight = 52))
        wirelessPath.addView(disconnect, match(top = 10, minHeight = 48))
        connectionPaths.addView(
            wiredPath,
            LinearLayout.LayoutParams(0, wrap(), 1f).apply {
                marginEnd = context.dp(12)
            },
        )
        connectionPaths.addView(
            wirelessPath,
            LinearLayout.LayoutParams(0, wrap(), 1f).apply {
                marginStart = context.dp(12)
            },
        )
        content.addView(connectionPaths, match(top = 24))
        scroll.addView(content, FrameLayout.LayoutParams(matchParent(), wrap()))
        view.addView(scroll, FrameLayout.LayoutParams(matchParent(), matchParent()))
        view.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            val density = context.resources.displayMetrics.density
            val wide = width > height
            val compact = width / density <= 840f || height / density <= 440f
            wideLayout = wide
            compactLayout = compact
            val horizontalPadding = context.dp(if (compact) 12 else 28)
            val verticalPadding = context.dp(if (compact) 8 else 24)
            content.setPadding(
                horizontalPadding,
                verticalPadding,
                horizontalPadding,
                verticalPadding,
            )
            masthead.textSize = if (compact) 21f else 25f
            settings.layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    context.dp(if (compact) 40 else 42),
                )
            connectionPaths.orientation =
                if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            (wiredPath.layoutParams as LinearLayout.LayoutParams).apply {
                this.width = if (wide) 0 else matchParent()
                weight = if (wide) 1f else 0f
                marginEnd = if (wide) context.dp(12) else 0
            }.also { wiredPath.layoutParams = it }
            (wirelessPath.layoutParams as LinearLayout.LayoutParams).apply {
                this.width = if (wide) 0 else matchParent()
                weight = if (wide) 1f else 0f
                marginStart = if (wide) context.dp(12) else 0
                topMargin = if (wide) 0 else context.dp(18)
            }.also { wirelessPath.layoutParams = it }
            relayoutConnectionPaths(height)
            latestModel?.let { model ->
                renderProtocols(model)
                renderDevices(model)
            }
        }
    }

    override fun render(state: HostUiState) {
        latestState = state
        val model = HostConnectionHomeResolver.resolve(
            state,
            context.getString(R.string.host_ui_usb_charge_only_description),
        ) ?: run {
            latestModel = null
            status.text = ""
            status.setTextColor(palette.accent)
            prompt.text = state.connection.status
            help.text = ""
            primary.visibility = View.GONE
            disconnect.visibility = View.GONE
            clear(protocolColumn)
            protocolDropdown.onItemSelectedListener = null
            protocolDropdown.visibility = View.GONE
            clear(deviceColumn)
            usbTitle.visibility = View.GONE
            wirelessTitle.visibility = View.GONE
            usbDescription.visibility = View.GONE
            return
        }
        latestModel = model
        status.text = context.getString(
            when {
                model.needsAttention -> R.string.host_ui_connection_needs_attention
                state.connection.phase == HostConnectionPhase.IDLE ->
                    R.string.host_settings_next_connection
                else -> R.string.host_ui_current_connection
            },
        ).uppercase()
        status.setTextColor(if (model.needsAttention) palette.danger else palette.accent)
        updateStatusVisibility(state)
        prompt.text = model.stage?.resolve(context)
            ?: state.connection.status
        help.text = model.help.resolve(context)
        primary.text = context.getString(model.primaryLabelResource).uppercase()
        primary.contentDescription = when (model.primaryAction) {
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
        primary.isEnabled = model.primaryEnabled
        primary.visibility = View.VISIBLE
        primary.alpha = if (model.primaryEnabled) 1f else 0.4f
        disconnect.visibility = if (model.showDisconnect) View.VISIBLE else View.GONE
        disconnect.contentDescription = context.getString(R.string.host_settings_disconnect)
        usbDescription.text = model.usbDescription
        usbTitle.visibility = View.VISIBLE
        wirelessTitle.visibility = View.VISIBLE
        usbDescription.visibility = View.VISIBLE
        settings.visibility = View.VISIBLE
        renderProtocols(model)
        renderDevices(model)
    }

    private fun renderProtocols(model: HostConnectionHomeModel) {
        val useDropdown = com.geekplay.ui.host.usesProtocolDropdown(
            model.protocolChoices.size,
        )
        placeProtocolSelector(useDropdown)
        // The choices already communicate their meaning. A second "protocol" heading adds
        // visual weight without helping the user decide, so reserve it for dropdown catalogs.
        protocolTitle.visibility = if (useDropdown) View.VISIBLE else View.GONE
        protocolColumn.visibility = if (useDropdown) View.GONE else View.VISIBLE
        protocolDropdown.visibility = if (useDropdown) View.VISIBLE else View.GONE
        if (useDropdown) {
            protocolDropdown.bindHostProtocolDropdown(
                palette = palette,
                choices = model.protocolChoices,
                selectedProtocol = model.protocol,
                selectionEnabled = model.selectionEnabled,
            ) { protocol ->
                onConnectionCommand(HostConnectionCommand.SelectProtocol(protocol))
            }
            return
        }
        val keys = model.protocolChoices.map { it.protocol.value }
        val reusable =
            protocolColumn.childCount == keys.size &&
                keys.indices.all { index ->
                    protocolColumn.getChildAt(index).tag == keys[index]
                }
        if (!reusable) {
            clear(protocolColumn)
            model.protocolChoices.forEachIndexed { index, choice ->
                protocolColumn.addView(
                    choice(choice.displayName.uppercase()) {}.apply {
                        tag = choice.protocol.value
                        contentDescription = choice.displayName
                    },
                    match(top = if (index == 0) 0 else 7, minHeight = 46),
                )
            }
        }
        model.protocolChoices.forEachIndexed { index, choice ->
            val button = protocolColumn.getChildAt(index) as Button
            button.text = choice.displayName.uppercase()
            button.contentDescription = choice.displayName
            button.setOnClickListener {
                val state = latestState ?: return@setOnClickListener
                if (
                    !model.selectionEnabled ||
                    !choice.selectable ||
                    choice.protocol == model.protocol
                ) {
                    return@setOnClickListener
                }
                onConnectionCommand(
                    HostConnectionCommand.SelectProtocol(choice.protocol),
                )
            }
            button.styleProtocolChoice(
                selected = choice.protocol == model.protocol,
                enabled = model.selectionEnabled && choice.selectable,
            )
        }
        relayoutProtocolChoices()
    }

    private fun renderDevices(model: HostConnectionHomeModel) {
        deviceTitle.visibility =
            if (model.candidateSelectionVisible && !compactLayout) {
                View.VISIBLE
            } else {
                View.GONE
            }
        deviceColumn.visibility =
            if (model.candidateSelectionVisible) View.VISIBLE else View.GONE
        if (!model.candidateSelectionVisible) {
            clear(deviceColumn)
            return
        }
        if (model.candidates.isEmpty()) {
            clear(deviceColumn)
            deviceColumn.addView(
                TextView(context).apply {
                    text = context.getString(R.string.host_ui_no_wireless_devices)
                    setTextColor(palette.secondaryText)
                    textSize = 14f
                },
                match(),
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
        clear(deviceColumn)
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
            match(minHeight = 48),
        )
        relayoutDevices()
    }

    private fun performPrimaryAction() {
        val model = latestModel ?: return
        if (!model.primaryEnabled) return
        when (model.primaryAction) {
            HostConnectionPrimaryAction.CONNECT_SELECTED_DEVICE,
            HostConnectionPrimaryAction.START_HOTSPOT_WAIT,
            -> onConnectionCommand(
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

    private fun choice(label: String, onClick: () -> Unit): Button =
        action(label, emphasized = false, onClick = onClick).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun action(
        label: String,
        emphasized: Boolean,
        onClick: () -> Unit,
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        letterSpacing = 0.06f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = 0
        minHeight = 0
        setPadding(context.dp(16), 0, context.dp(16), 0)
        stateListAnimator = null
        setTextColor(if (emphasized) palette.buttonText else palette.primaryText)
        background = panelBackground(
            if (emphasized) palette.accent else Color.TRANSPARENT,
            if (emphasized) palette.accent else palette.outline,
        )
        setOnClickListener { onClick() }
    }

    private fun Button.styleChoice(selected: Boolean, enabled: Boolean) {
        isSelected = selected
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.45f
        setTextColor(if (selected) palette.accentSurfaceText else palette.primaryText)
        background = panelBackground(
            if (selected) palette.accentSurface else Color.TRANSPARENT,
            if (selected) palette.accent else palette.outline,
        )
    }

    private fun Button.styleProtocolChoice(selected: Boolean, enabled: Boolean) {
        isSelected = selected
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.45f
        setTextColor(if (selected) palette.accentSurfaceText else palette.primaryText)
        background = panelBackground(
            if (selected) palette.accentSurface else Color.TRANSPARENT,
            if (selected) palette.accent else Color.TRANSPARENT,
        )
    }

    private fun relayoutConnectionPaths(height: Int) {
        if (!wideLayout) {
            connectionPaths.layoutParams =
                (connectionPaths.layoutParams as LinearLayout.LayoutParams).apply {
                    this.height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
            return
        }
        connectionPaths.layoutParams =
            (connectionPaths.layoutParams as LinearLayout.LayoutParams).apply {
                val protocolChoicesHeight =
                    if (protocolColumn.parent === content) protocolColumn.measuredHeight else 0
                this.height = (
                    height -
                        content.paddingTop -
                        content.paddingBottom -
                        statusBar.measuredHeight -
                        rule.measuredHeight -
                        protocolTitle.measuredHeight -
                        protocolChoicesHeight -
                        protocolDropdown.measuredHeight -
                        context.dp(if (compactLayout) 42 else 76)
                    ).coerceAtLeast(context.dp(180))
            }
        (wiredPath.layoutParams as LinearLayout.LayoutParams).apply {
            this.height = ViewGroup.LayoutParams.MATCH_PARENT
        }.also { wiredPath.layoutParams = it }
        (wirelessPath.layoutParams as LinearLayout.LayoutParams).apply {
            this.height = ViewGroup.LayoutParams.MATCH_PARENT
        }.also { wirelessPath.layoutParams = it }
        prompt.textSize = if (compactLayout) 17f else 28f
        prompt.maxLines = if (compactLayout) 2 else 3
        help.visibility = if (compactLayout) View.GONE else View.VISIBLE
        usbDescription.maxLines = if (compactLayout) 3 else Int.MAX_VALUE
        latestState?.let(::updateStatusVisibility)
        primary.layoutParams = (primary.layoutParams as LinearLayout.LayoutParams).apply {
            this.height = context.dp(if (compactLayout) 36 else 52)
            topMargin = context.dp(if (compactLayout) 6 else 18)
        }
    }

    private fun updateStatusVisibility(state: HostUiState) {
        status.visibility =
            if (
                compactLayout ||
                state.connection.phase == HostConnectionPhase.IDLE
            ) {
                View.GONE
            } else {
                View.VISIBLE
            }
    }

    private fun placeProtocolSelector(useDropdown: Boolean) {
        val placeInHeader = wideLayout && compactLayout && !useDropdown
        val expectedParent = if (placeInHeader) statusBar else content
        if (protocolColumn.parent !== expectedParent) {
            (protocolColumn.parent as? ViewGroup)?.removeView(protocolColumn)
            if (placeInHeader) {
                statusBar.addView(
                    protocolColumn,
                    statusBar.childCount - 1,
                    LinearLayout.LayoutParams(wrap(), wrap()).apply {
                        marginEnd = context.dp(18)
                    },
                )
            } else {
                content.addView(
                    protocolColumn,
                    content.indexOfChild(protocolTitle) + 1,
                    match(top = 8),
                )
            }
        }
        protocolColumn.background =
            if (placeInHeader) {
                panelBackground(palette.surfaceElevated, palette.outline)
            } else {
                null
            }
        val inset = if (placeInHeader) context.dp(2) else 0
        protocolColumn.setPadding(inset, inset, inset, inset)
    }

    private fun relayoutProtocolChoices() {
        protocolColumn.orientation = LinearLayout.HORIZONTAL
        for (index in 0 until protocolColumn.childCount) {
            protocolColumn.getChildAt(index).layoutParams =
                if (wideLayout && compactLayout) {
                    LinearLayout.LayoutParams(
                        context.dp(140),
                        context.dp(40),
                    ).apply { marginStart = context.dp(if (index == 0) 0 else 2) }
                } else {
                    LinearLayout.LayoutParams(0, context.dp(46), 1f).apply {
                        marginStart = context.dp(if (index == 0) 0 else 7)
                    }
                }
        }
    }

    private fun relayoutDevices() {
        if (!wideLayout || !compactLayout) return
        for (index in 0 until deviceColumn.childCount) {
            deviceColumn.getChildAt(index).layoutParams = match(minHeight = 36)
        }
    }

    private fun sectionTitle(resource: Int): TextView = TextView(context).apply {
        text = context.getString(resource).uppercase()
        setTextColor(palette.secondaryText)
        textSize = 12f
        letterSpacing = 0.08f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
    }

    private fun panelBackground(color: Int, outline: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = context.dp(3).toFloat()
            setColor(color)
            setStroke(context.dp(1), outline)
        }

    private fun clear(parent: LinearLayout) {
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            val spinner = child as? android.widget.Spinner
            if (spinner != null) {
                spinner.onItemSelectedListener = null
            } else {
                child.setOnClickListener(null)
            }
        }
        parent.removeAllViews()
    }

    override fun setStageMaxWidth(widthPixels: Int) {
        prompt.maxWidth = widthPixels
        help.maxWidth = widthPixels
    }

    override fun close() {
        clear(protocolColumn)
        protocolDropdown.onItemSelectedListener = null
        clear(deviceColumn)
        settings.setOnClickListener(null)
        primary.setOnClickListener(null)
        disconnect.setOnClickListener(null)
    }

    private fun match(top: Int = 0, minHeight: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(matchParent(), wrap()).apply {
            topMargin = context.dp(top)
            if (minHeight > 0) height = context.dp(minHeight)
        }

    private fun matchParent(): Int = ViewGroup.LayoutParams.MATCH_PARENT
    private fun wrap(): Int = ViewGroup.LayoutParams.WRAP_CONTENT
}
