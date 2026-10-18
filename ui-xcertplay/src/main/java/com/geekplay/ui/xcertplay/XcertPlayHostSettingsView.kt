package com.geekplay.ui.xcertplay

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostSafeAreaEditorUiState
import com.geekplay.ui.host.HostSafeAreaEditorView
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostSettingsControls
import com.geekplay.ui.host.HostSettingsDraftController
import com.geekplay.ui.host.HostSettingsDynamicView
import com.geekplay.ui.host.HostSettingsPages
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCatalog
import com.geekplay.ui.host.R
import com.geekplay.ui.host.clearHostSettingsListeners
import com.geekplay.ui.host.dp
import com.geekplay.ui.host.hostLayoutSpec
import com.geekplay.ui.host.hostSettingsActionButton
import com.geekplay.ui.host.hostSettingsIconButton
import com.geekplay.ui.host.hostSettingsTitle
import com.geekplay.ui.host.hostSettingsStructureKey

/**
 * The XcertPlay settings presentation adapted to the current typed host contract.
 * It deliberately remains a single dark, scrolling panel instead of adopting GeekPlay's
 * category navigation. Protocol/session ownership stays outside this view.
 */
class XcertPlayHostSettingsView(
    private val context: Context,
    initialState: HostSettingsUiState,
    private val uiCatalog: HostUiCatalog,
    private val palette: HostSettingsPalette,
    private val commands: HostCommandCallbacks,
) : HostSettingsView {
    private val controls = HostSettingsControls(context, palette)
    private var state = initialState
    private var layoutSpec = context.hostLayoutSpec(
        context.resources.displayMetrics.widthPixels,
        context.resources.displayMetrics.heightPixels,
    )
    private var workspace: ScrollView? = null
    private var workspaceScrollY = 0
    private var restoredAnchor: String? = null
    private var layoutRebuildPending = false
    private var safeAreaEditor: HostSafeAreaEditorView? = null
    private val draftController = HostSettingsDraftController(
        state = { state },
        publish = { state = it },
        commands = commands,
    )

    override val view = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(
            R.string.host_settings_screen,
            state.productIdentity.displayName,
            uiCatalog.require(state.draft.host.uiMode).settingsAccessibilityLabel,
        )
    }

    private val pages = HostSettingsPages(
        context = context,
        controls = controls,
        uiCatalog = uiCatalog,
        state = { state },
        onProtocolEnabledChanged = { protocol, enabled ->
            draftController.changeProtocolEnabled(protocol, enabled)
            rebuild()
        },
        onConnectionKindEnabledChanged = { protocol, kind, methods, enabled ->
            draftController.changeConnectionKindEnabled(protocol, kind, methods, enabled)
            rebuild()
        },
        onHostChanged = draftController::changeHost,
        onAudioChanged = draftController::changeAudio,
        onPerformanceChanged = draftController::changePerformance,
        onConnectionPreferencesChanged = { method, network ->
            if (draftController.changeConnectionPreferences(method, network)) rebuild()
        },
        onProtocolSettingsChanged = draftController::changeProtocolSettings,
        commands = commands,
    )

    private val layoutListener =
        View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                val next = context.hostLayoutSpec(width, height)
                if (next.layoutKey != layoutSpec.layoutKey) {
                    layoutSpec = next
                    scheduleLayoutRebuild()
                }
            }
        }
    private val layoutRebuild = Runnable {
        layoutRebuildPending = false
        rebuild()
    }

    init {
        rebuild()
        view.addOnLayoutChangeListener(layoutListener)
    }

    override fun render(state: HostSettingsUiState) {
        val structureChanged =
            this.state.hostSettingsStructureKey() != state.hostSettingsStructureKey()
        this.state = state
        if (structureChanged) rebuild() else refreshDynamicContent()
    }

    override fun navigateBack(): Boolean = false

    override fun navigationDestination(): String? = restoredAnchor

    override fun restoreNavigationDestination(destination: String?) {
        restoredAnchor = destination?.takeIf(XcertPlaySettingsAnchor::contains)
        scrollToRestoredPosition()
    }

    override fun close() {
        view.removeOnLayoutChangeListener(layoutListener)
        view.removeCallbacks(layoutRebuild)
        layoutRebuildPending = false
        clearHostSettingsListeners(view)
        workspace = null
        safeAreaEditor = null
    }

    private fun scheduleLayoutRebuild() {
        if (layoutRebuildPending) return
        layoutRebuildPending = true
        view.post(layoutRebuild)
    }

    private fun rebuild() {
        workspace?.let { workspaceScrollY = it.scrollY }
        clearHostSettingsListeners(view)
        view.removeAllViews()
        workspace = null
        safeAreaEditor = null
        val editor = state.protocolUiState.editor
        view.addView(
            if (editor == null) buildSettingsOverlay() else buildEditor(editor),
            matchParent(),
        )
        scrollToRestoredPosition()
    }

    private fun buildSettingsOverlay(): View =
        FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            val panel = FrameLayout(context).apply {
                setBackgroundColor(palette.background)
            }
            panel.addView(buildWorkspace(), matchParent())
            panel.addView(
                hostSettingsActionButton(
                    context = context,
                    text = "×",
                    palette = palette,
                ) { commands.settings(HostSettingsCommand.Cancel) }.apply {
                    textSize = 22f
                    contentDescription = context.getString(R.string.host_settings_cancel)
                    setPadding(0, 0, 0, 0)
                },
                FrameLayout.LayoutParams(context.dp(48), context.dp(48), Gravity.TOP or Gravity.START)
                    .apply {
                        leftMargin = context.dp(16)
                        topMargin = context.dp(16)
                    },
            )
            addView(
                panel,
                FrameLayout.LayoutParams(
                    minOf(context.resources.displayMetrics.widthPixels, MAX_SETTINGS_PANEL_WIDTH_PX),
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER,
                ),
            )
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val desiredWidth = minOf(width, MAX_SETTINGS_PANEL_WIDTH_PX)
                if (panel.layoutParams.width != desiredWidth) {
                    panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).apply {
                        this.width = desiredWidth
                    }
                }
            }
        }

    private fun buildWorkspace(): ScrollView =
        ScrollView(context).apply {
            id = R.id.host_settings_workspace
            tag = XCERTPLAY_DESTINATION
            isFillViewport = true
            clipToPadding = false
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(
                        context.dp(if (layoutSpec.isCompact) 24 else 48),
                        context.dp(if (layoutSpec.isCompact) 28 else 36),
                        context.dp(if (layoutSpec.isCompact) 24 else 48),
                        context.dp(36),
                    )
                    addView(
                        hostSettingsTitle(
                            context = context,
                            text = context.getString(R.string.host_settings_xcertplay_title),
                            color = palette.primaryText,
                            sizeSp = if (layoutSpec.isCompact) 26f else 32f,
                        ).apply {
                            setPadding(context.dp(56), 0, 0, 0)
                        },
                        matchWidth(),
                    )
                    addSettingsContent()
                    addView(
                        hostSettingsActionButton(
                            context = context,
                            text = context.getString(R.string.host_settings_save_and_reconnect),
                            palette = palette,
                            primary = true,
                        ) { commands.settings(HostSettingsCommand.Save) },
                        matchWidth(topMargin = 22),
                    )
                },
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }.also { workspace = it }

    private fun LinearLayout.addSettingsContent() {
        anchor(XcertPlaySettingsAnchor.CONNECTION)
        pages.addConnectionControl(this)
        anchor(XcertPlaySettingsAnchor.APPEARANCE)
        pages.addAppearance(this)
        anchor(XcertPlaySettingsAnchor.DISPLAY)
        pages.addDisplay(this, includeAdvancedCodec = false)
        anchor(XcertPlaySettingsAnchor.AUDIO)
        pages.addAudio(this, includeAdvancedMapping = false)
        anchor(XcertPlaySettingsAnchor.DRIVING)
        pages.addDriving(this)
        anchor(XcertPlaySettingsAnchor.LOCATION)
        pages.addLocation(this)
        anchor(XcertPlaySettingsAnchor.IDENTITY)
        pages.addIdentity(this)
        anchor(XcertPlaySettingsAnchor.LANGUAGE)
        pages.addLanguage(this)
        anchor(XcertPlaySettingsAnchor.DIAGNOSTICS)
        pages.addDiagnostics(this)
        anchor(XcertPlaySettingsAnchor.ADVANCED)
        pages.addStartup(this)
        pages.addAdvanced(this)
        anchor(XcertPlaySettingsAnchor.ABOUT)
        pages.addAbout(this, includeExit = true)
    }

    private fun LinearLayout.anchor(name: String) {
        addView(
            View(context).apply { tag = name },
            LinearLayout.LayoutParams(1, 1).apply {
                topMargin = context.dp(if (childCount == 1) 24 else 18)
            },
        )
    }

    private fun scrollToRestoredPosition() {
        val scroll = workspace ?: return
        scroll.post {
            if (workspace !== scroll) return@post
            val anchor = restoredAnchor?.let { scroll.findViewWithTag<View>(it) }
            scroll.scrollTo(0, anchor?.top ?: workspaceScrollY)
        }
    }

    private fun refreshDynamicContent() {
        updateStatus(
            HostSettingsDynamicView.CONNECTION_STATUS,
            state.connection.status,
            state.connection.phase == HostConnectionPhase.FAILED,
        )
        view.findViewWithTag<TextView>(HostSettingsDynamicView.CONNECTION_DETAIL)
            ?.text = state.connection.detail
        updateStatus(
            HostSettingsDynamicView.HOTSPOT_STATUS,
            state.hotspotSummary,
            state.manualHotspotError != null,
        )
        pages.refreshProductDraft(view)
        pages.refreshProtocolDynamicContent(view)
        pages.refreshDaytimeRunningLight(view)
        pages.refreshMaintenance(view)
    }

    private fun updateStatus(tag: HostSettingsDynamicView, value: String, attention: Boolean) {
        val status = view.findViewWithTag<LinearLayout>(tag) ?: return
        (status.getChildAt(1) as? TextView)?.apply {
            text = value
            setTextColor(if (attention) palette.warning else palette.primaryText)
        }
    }

    private fun buildEditor(editorState: HostSafeAreaEditorUiState): View {
        val editor = HostSafeAreaEditorView(context, palette.accent).also {
            safeAreaEditor = it
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            addView(
                LinearLayout(context).apply {
                    id = R.id.host_settings_toolbar
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val verticalPadding =
                        (layoutSpec.toolbarHeightDp - 46).coerceAtLeast(0) / 2
                    setPadding(
                        context.dp(if (layoutSpec.isCompact) 8 else 12),
                        context.dp(verticalPadding),
                        context.dp(if (layoutSpec.isCompact) 8 else 12),
                        context.dp(verticalPadding),
                    )
                    setBackgroundColor(palette.toolbar)
                    addView(
                        hostSettingsIconButton(
                            context,
                            R.drawable.ic_dp_back,
                            context.getString(R.string.host_settings_cancel),
                            palette,
                        ) { editorState.onCancel() },
                        LinearLayout.LayoutParams(context.dp(46), context.dp(46)),
                    )
                    addView(
                        hostSettingsTitle(
                            context,
                            context.getString(R.string.host_settings_safe_area),
                            palette.primaryText,
                            20f,
                        ),
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            1f,
                        ).apply { marginStart = context.dp(12) },
                    )
                    addView(
                        hostSettingsActionButton(
                            context,
                            context.getString(R.string.host_settings_save),
                            palette,
                            primary = true,
                        ) {
                            editor.currentAreaForSource()?.let { area ->
                                editorState.onSave(area)
                            }
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            context.dp(46),
                        ),
                    )
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(layoutSpec.toolbarHeightDp),
                ),
            )
            addView(
                editor,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
            post { editor.setArea(editorState.area, editorState.sourceSize) }
        }
    }

    private fun matchParent(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )

    private fun matchWidth(topMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { this.topMargin = context.dp(topMargin) }

    private companion object {
        const val MAX_SETTINGS_PANEL_WIDTH_PX = 1200
        const val XCERTPLAY_DESTINATION = "XCERTPLAY"
    }
}

private object XcertPlaySettingsAnchor {
    const val CONNECTION = "CONNECTION"
    const val APPEARANCE = "APPEARANCE"
    const val DISPLAY = "DISPLAY"
    const val AUDIO = "AUDIO"
    const val DRIVING = "DRIVING"
    const val LOCATION = "LOCATION"
    const val IDENTITY = "IDENTITY"
    const val LANGUAGE = "LANGUAGE"
    const val DIAGNOSTICS = "DIAGNOSTICS"
    const val ADVANCED = "ADVANCED"
    const val ABOUT = "ABOUT"

    private val all = setOf(
        CONNECTION, APPEARANCE, DISPLAY, AUDIO, DRIVING, LOCATION,
        IDENTITY, LANGUAGE, DIAGNOSTICS, ADVANCED, ABOUT,
    )

    fun contains(value: String): Boolean = value in all
}
