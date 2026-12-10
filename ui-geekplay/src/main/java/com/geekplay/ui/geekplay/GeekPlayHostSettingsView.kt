package com.geekplay.ui.geekplay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostLayoutSpec
import com.geekplay.ui.host.HostSafeAreaEditorUiState
import com.geekplay.ui.host.HostSafeAreaEditorView
import com.geekplay.ui.host.HostSettingsControls
import com.geekplay.ui.host.HostSettingsDraftController
import com.geekplay.ui.host.HostSettingsDynamicView
import com.geekplay.ui.host.HostSettingsCategory
import com.geekplay.ui.host.HostSettingsGroup
import com.geekplay.ui.host.HostSettingsGroupCatalog
import com.geekplay.ui.host.HostSettingsPages
import com.geekplay.ui.host.hostSettingsGroupRow
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.R
import com.geekplay.ui.host.clearHostSettingsListeners
import com.geekplay.ui.host.dp
import com.geekplay.ui.host.hostLayoutSpec
import com.geekplay.ui.host.hostSettingsDivider
import com.geekplay.ui.host.hostSettingsStateBackground
import com.geekplay.ui.host.hostSettingsStructureKey
import com.geekplay.ui.host.hostSettingsTitle
import com.geekplay.ui.host.hostSettingsWorkspaceContent

data class HostSettingsScrollSnapshot(
    val navigationX: Int,
    val workspaceY: Int,
)

class HostSettingsScrollState<Destination : Any> {
    private var navigationX = 0
    private val workspaceYByDestination = mutableMapOf<Destination, Int>()

    fun capture(
        destination: Destination,
        navigationX: Int?,
        workspaceY: Int?,
    ) {
        navigationX?.let { this.navigationX = it.coerceAtLeast(0) }
        workspaceY?.let { workspaceYByDestination[destination] = it.coerceAtLeast(0) }
    }

    fun snapshot(destination: Destination): HostSettingsScrollSnapshot =
        HostSettingsScrollSnapshot(
            navigationX = navigationX,
            workspaceY = workspaceYByDestination[destination] ?: 0,
        )
}

fun horizontalScrollToReveal(
    currentScrollX: Int,
    viewportWidth: Int,
    contentWidth: Int,
    itemLeft: Int,
    itemRight: Int,
): Int {
    val visibleStart = currentScrollX.coerceAtLeast(0)
    val visibleEnd = visibleStart + viewportWidth.coerceAtLeast(0)
    val requested = when {
        itemLeft < visibleStart -> itemLeft
        itemRight > visibleEnd -> itemRight - viewportWidth
        else -> visibleStart
    }
    return requested.coerceIn(0, (contentWidth - viewportWidth).coerceAtLeast(0))
}

class GeekPlayHostSettingsView(
    private val context: Context,
    initialState: HostSettingsUiState,
    private var palette: HostSettingsPalette,
    private val commands: HostCommandCallbacks,
) : HostSettingsView {
    private enum class Category(
        val titleResource: Int,
        val iconResource: Int,
        val group: HostSettingsCategory,
    ) {
        CONNECTION(
            R.string.host_settings_category_connection,
            R.drawable.ic_settings_connection,
            HostSettingsCategory.CONNECTION,
        ),
        DRIVING(
            R.string.host_settings_category_driving,
            R.drawable.ic_settings_driving,
            HostSettingsCategory.DRIVING,
        ),
        DISPLAY(
            R.string.host_settings_category_display,
            R.drawable.ic_settings_display,
            HostSettingsCategory.DISPLAY,
        ),
        SOUND(
            R.string.host_settings_category_sound,
            R.drawable.ic_settings_audio,
            HostSettingsCategory.SOUND,
        ),
        SYSTEM(
            R.string.host_settings_category_system,
            R.drawable.ic_settings,
            HostSettingsCategory.SYSTEM,
        ),
    }

    private companion object {
        /** Separates the category from the selected group in a navigation destination. */
        const val DESTINATION_SEPARATOR = "#"
    }

    private data class ScrollDestination(val category: Category, val groupId: String? = null)

    private val controls = HostSettingsControls(
        context = context,
        palette = palette,
        metricsProvider = {
            val contentSpec = if (layoutSpec.usesThreePaneContent) layoutSpec.detailPane() else layoutSpec
            contentSpec.settingsMetrics
        },
        sectionHeadingsVisible = { !layoutSpec.usesThreePaneContent },
    )
    private var state = initialState
    private var settingsModified = false
    private var selectedCategory = Category.CONNECTION
    private var selectedGroupId: String? = null
    private var groupList: LinearLayout? = null
    private var detailPane: FrameLayout? = null
    private var layoutSpec = measuredLayoutSpec(
        context.resources.displayMetrics.widthPixels,
        context.resources.displayMetrics.heightPixels,
    )
    private var displayedDestination = ScrollDestination(selectedCategory)
    private var compactNavigation: HorizontalScrollView? = null
    private var workspace: ScrollView? = null
    private val scrollState = HostSettingsScrollState<ScrollDestination>()
    private val groupListScrollByCategory = mutableMapOf<Category, Int>()
    private var layoutRebuildPending = false
    private var safeAreaEditor: HostSafeAreaEditorView? = null
    private var finishEditor: (() -> Unit)? = null
    private var locationPageVisible = false
    private val draftController = HostSettingsDraftController(
        state = { state },
        publish = { settingsModified = true; render(it) },
        commands = commands,
    )
    override val view = FrameLayout(context).apply {
        setBackgroundColor(palette.background)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(
            R.string.host_settings_screen,
            state.productIdentity.displayName,
            "GeekPlay",
        )
    }
    private val pages = HostSettingsPages(
        context = context,
        controls = controls,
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
        onLocationChanged = draftController::changeLocation,
        onPerformanceChanged = draftController::changePerformance,
        onConnectionPreferencesChanged = { method, network ->
            if (draftController.changeConnectionPreferences(method, network)) rebuild()
        },
        onProtocolSettingsChanged = draftController::changeProtocolSettings,
        commands = commands,
    )
    private val groupCatalog = HostSettingsGroupCatalog(context, pages)
    private val layoutListener =
        View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            val widthChanged = width != oldRight - oldLeft
            if (widthChanged || height != oldBottom - oldTop) {
                // An IME resize reduces the scroll viewport, not the editor's layout mode.
                if (!widthChanged && view.findFocus() is EditText) return@OnLayoutChangeListener
                val next = measuredLayoutSpec(width, height)
                val geometryChanged = next.layoutKey != layoutSpec.layoutKey
                layoutSpec = next
                if (geometryChanged) {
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
        if (this.state.draft.audio != state.draft.audio) settingsModified = true
        val nextPalette = geekPlayHostPalette(context, state.draft.host.appearance)
        val paletteChanged = palette != nextPalette
        val appearanceChanged = this.state.draft.host.appearance != state.draft.host.appearance
        val structureChanged =
            this.state.hostSettingsStructureKey() != state.hostSettingsStructureKey()
        this.state = state
        if (paletteChanged) {
            palette = nextPalette
            controls.palette = nextPalette
            view.setBackgroundColor(palette.background)
        }
        if (structureChanged || paletteChanged || appearanceChanged) {
            rebuild()
        } else {
            refreshDynamicContent()
        }
    }

    /**
     * Encodes the current location so a remount returns to the same group.
     *
     * The group id is appended only when the three-pane layout is active; a window that later
     * becomes too narrow for a group list still restores its category.
     */
    override fun navigationDestination(): String =
        selectedGroupId
            ?.takeIf { layoutSpec.usesThreePaneContent }
            ?.let { "${selectedCategory.name}$DESTINATION_SEPARATOR$it" }
            ?: selectedCategory.name

    override fun restoreNavigationDestination(destination: String?) {
        if (destination == null) return
        val separator = destination.indexOf(DESTINATION_SEPARATOR)
        val categoryName =
            if (separator >= 0) destination.substring(0, separator) else destination
        val restored = Category.entries.firstOrNull { it.name == categoryName } ?: return
        val restoredGroupId =
            if (separator >= 0) destination.substring(separator + 1) else null
        val changed = restored != selectedCategory || restoredGroupId != selectedGroupId
        selectedCategory = restored
        selectedGroupId = restoredGroupId
        if (changed) rebuild()
    }

    override fun navigateBack(): Boolean {
        finishEditor?.let { it(); return true }
        commands.settings(HostSettingsCommand.EndTransientInteraction)
        commands.settings(HostSettingsCommand.Save)
        return true
    }

    override fun close() {
        if (locationPageVisible) {
            locationPageVisible = false
            commands.settings(HostSettingsCommand.ObserveLocationPage(false))
        }
        pages.close()
        view.removeOnLayoutChangeListener(layoutListener)
        view.removeCallbacks(layoutRebuild)
        layoutRebuildPending = false
        clearHostSettingsListeners(view)
        safeAreaEditor = null
        finishEditor = null
    }

    private fun scheduleLayoutRebuild() {
        if (layoutRebuildPending) return
        layoutRebuildPending = true
        view.post(layoutRebuild)
    }

    private fun rebuild() {
        captureScrollPositions()
        clearHostSettingsListeners(view)
        view.removeAllViews()
        compactNavigation = null
        workspace = null
        groupList = null
        detailPane = null
        safeAreaEditor = null
        finishEditor = null
        val editor = state.protocolUiState.editor
        if (editor != null) {
            view.addView(buildEditor(editor), matchParent())
        } else {
            view.addView(
                when {
                    layoutSpec.usesThreePaneContent -> buildThreePaneSettings()
                    layoutSpec.usesVerticalNavigation -> buildWideSettings()
                    else -> buildCompactSettings()
                },
                matchParent(),
            )
        }
        restoreScrollPositions()
        notifyLocationPageVisibility()
    }

    private fun notifyLocationPageVisibility() {
        val visible = view.findViewWithTag<View>(com.geekplay.ui.host.HostSettingsDynamicView.LOCATION_STATUS) != null
        if (visible == locationPageVisible) return
        locationPageVisible = visible
        commands.settings(HostSettingsCommand.ObserveLocationPage(visible))
    }

    /**
     * Three-pane settings: category rail, group list of the current category, and the rows of the
     * selected group.
     *
     * Selecting a group replaces only the detail pane, so the group list keeps its scroll position
     * and the user never loses the overview. Group ids are the navigation destination.
     */
    private fun buildThreePaneSettings(): View {
        compactNavigation = null
        val navigation = buildNavigation(vertical = true)
        val list = LinearLayout(context).apply {
            id = R.id.host_settings_group_list
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surface)
        }
        val detail = FrameLayout(context).apply {
            id = R.id.host_settings_detail_pane
            setBackgroundColor(palette.background)
        }
        groupList = list
        detailPane = detail
        renderGroupList(list)
        renderDetailPane(detail)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        LinearLayout(context).apply {
                            id = R.id.host_settings_navigation_rail
                            orientation = LinearLayout.VERTICAL
                            setPadding(
                                context.dp(if (layoutSpec.usesIconOnlyNavigation) 4 else 10),
                                context.dp(12),
                                context.dp(if (layoutSpec.usesIconOnlyNavigation) 4 else 10),
                                context.dp(10),
                            )
                            setBackgroundColor(palette.navigation)
                            addView(buildReturnHeader(railContentWidth = context.dp(layoutSpec.railWidthDp) - paddingStart - paddingEnd))
                            addView(
                                ScrollView(context).apply {
                                    // Fill the viewport so the category rows can share the rail
                                    // height equally, exactly like the reference weightSum rail,
                                    // and still scroll when the window is shorter than five rows.
                                    isFillViewport = true
                                    isVerticalScrollBarEnabled = false
                                    addView(
                                        navigation,
                                        ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ),
                                    )
                                },
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    0,
                                    1f,
                                ).apply { topMargin = context.dp(if (layoutSpec.isShortLandscape) 2 else 10) },
                            )
                        },
                        LinearLayout.LayoutParams(
                            context.dp(layoutSpec.railWidthDp),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        hostSettingsDivider(context, palette.outline),
                        LinearLayout.LayoutParams(
                            context.dp(1),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        list,
                        LinearLayout.LayoutParams(
                            context.dp(layoutSpec.listPaneWidthDp),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        hostSettingsDivider(context, palette.outline),
                        LinearLayout.LayoutParams(
                            context.dp(1),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        detail,
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            1f,
                        ),
                    )
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
        }
    }

    private fun renderGroupList(container: LinearLayout) {
        val groups = currentGroups()
        val selected = effectiveGroupId(groups)
        clearHostSettingsListeners(container)
        container.removeAllViews()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), context.dp(12), context.dp(10), context.dp(12))
        }
        groups.forEach { group ->
            rows.addView(
                hostSettingsGroupRow(
                    context = context,
                    title = group.title,
                    note = group.note,
                    palette = palette,
                    metrics = controls.metrics,
                    selected = group.id == selected,
                    minimumHeightDp = controls.metrics.listRowHeightDp,
                    onClick = { selectGroup(group.id) },
                ).apply { tag = group.id },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = context.dp(4) },
            )
        }
        container.addView(
            ScrollView(context).apply {
                isFillViewport = false
                addView(rows)
                val position = groupListScrollByCategory[selectedCategory] ?: 0
                post { if (parent === container) scrollTo(0, position) }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )
    }

    private fun buildDetailScroll(group: HostSettingsGroup): ScrollView =
        ScrollView(context).apply {
            id = R.id.host_settings_workspace
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(palette.background)
            val content = hostSettingsWorkspaceContent(
                context = context,
                spec = layoutSpec.detailPane(),
                controls = controls,
            ) {
                group.render(this)
                pages.enforceTransientEditLock(this)
                addConnectionEditNotice()
            }
            addView(content)
        }

    private fun currentGroups(): List<HostSettingsGroup> =
        groupCatalog.groups(selectedCategory.group)

    private fun effectiveGroupId(groups: List<HostSettingsGroup>): String? =
        selectedGroupId?.takeIf { id -> groups.any { it.id == id } }
            ?: groups.firstOrNull()?.id

    private fun selectGroup(groupId: String) {
        val groups = currentGroups()
        if (groupId == effectiveGroupId(groups)) return
        captureScrollPositions()
        commands.settings(HostSettingsCommand.EndTransientInteraction)
        selectedGroupId = groupId
        val list = groupList ?: run { rebuild(); return }
        groups.forEach { group ->
            list.findViewWithTag<LinearLayout>(group.id)?.let { row ->
                val selected = group.id == groupId
                row.isSelected = selected
                row.background = hostSettingsStateBackground(
                    context = context,
                    normalColor = if (selected) palette.accentSurface else android.graphics.Color.TRANSPARENT,
                    focusedColor = palette.accentSurface,
                    outlineColor = android.graphics.Color.TRANSPARENT,
                    radiusDp = 8,
                )
                (row.getChildAt(0) as? TextView)?.apply {
                    setTextColor(
                        if (selected) palette.accentSurfaceText else palette.primaryText,
                    )
                }
                row.findViewById<TextView>(R.id.host_settings_group_note)?.setTextColor(
                    palette.secondaryText,
                )
            }
        }
        detailPane?.let(::renderDetailPane)
        restoreWorkspacePosition()
    }

    private fun renderDetailPane(pane: FrameLayout) {
        val groups = currentGroups()
        val selectedId = effectiveGroupId(groups)
        clearHostSettingsListeners(pane)
        pane.removeAllViews()
        workspace = null
        displayedDestination = ScrollDestination(selectedCategory, selectedId)
        val selected = groups.firstOrNull { it.id == selectedId } ?: return
        val scroll = buildDetailScroll(selected)
        pane.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(context).apply {
                    val inset = context.dp(layoutSpec.detailPane().contentHorizontalPaddingDp)
                    setPadding(inset, 0, inset, 0)
                    gravity = Gravity.CENTER_VERTICAL
                    addView(controls.text(selected.title, maxOf(22f, 38f * controls.metrics.scale), palette.primaryText, bold = true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    selected.scopeLabel?.let { scope ->
                        addView(controls.text(scope, controls.metrics.noteSizeSp, palette.secondaryText).apply {
                            id = R.id.host_settings_scope
                            maxWidth = context.dp((layoutSpec.detailPaneWidthDp * 0.48f).toInt())
                            maxLines = 2
                            gravity = Gravity.END
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginStart = context.dp(16)
                        })
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(maxOf(44, (80 * controls.metrics.scale).toInt()))))
                addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(controls.text(if (settingsModified) context.getString(R.string.host_settings_modified) else "", controls.metrics.noteSizeSp, palette.secondaryText).apply {
                    id = R.id.host_settings_feedback
                    val inset = context.dp(layoutSpec.detailPane().contentHorizontalPaddingDp)
                    setPadding(inset, 0, inset, 0)
                    gravity = Gravity.CENTER_VERTICAL
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp((36 * controls.metrics.scale).toInt().coerceAtLeast(22))))
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        workspace = scroll
        notifyLocationPageVisibility()
    }

    private fun buildWideSettings(): View {
        compactNavigation = null
        val navigation = buildNavigation(vertical = true)
        val workspace = buildWorkspace()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        LinearLayout(context).apply {
                            id = R.id.host_settings_navigation_rail
                            orientation = LinearLayout.VERTICAL
                            setPadding(
                                context.dp(
                                    when {
                                        layoutSpec.usesIconOnlyNavigation -> 4
                                        layoutSpec.isShortLandscape -> 6
                                        else -> 10
                                    },
                                ),
                                context.dp(if (layoutSpec.isShortLandscape) 4 else 12),
                                context.dp(
                                    when {
                                        layoutSpec.usesIconOnlyNavigation -> 4
                                        layoutSpec.isShortLandscape -> 6
                                        else -> 10
                                    },
                                ),
                                context.dp(if (layoutSpec.isShortLandscape) 4 else 10),
                            )
                            setBackgroundColor(palette.navigation)
                            addView(buildReturnHeader(railContentWidth = context.dp(layoutSpec.railWidthDp) - paddingStart - paddingEnd))
                            addView(
                                ScrollView(context).apply {
                                    isFillViewport = true
                                    isVerticalScrollBarEnabled = false
                                    addView(
                                        navigation,
                                        ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ),
                                    )
                                },
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    0,
                                    1f,
                                ).apply {
                                    topMargin = context.dp(
                                        if (layoutSpec.isShortLandscape) 2 else 10,
                                    )
                                },
                            )
                        },
                        LinearLayout.LayoutParams(
                            context.dp(layoutSpec.railWidthDp),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        hostSettingsDivider(context, palette.outline),
                        LinearLayout.LayoutParams(
                            context.dp(1),
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    addView(
                        workspace,
                        LinearLayout.LayoutParams(
                            0,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            1f,
                        ),
                    )
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
        }
    }

    private fun buildCompactSettings(): View {
        val navigationScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(palette.navigation)
            addView(
                buildNavigation(vertical = false),
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    context.dp(layoutSpec.navigationRowHeightDp),
                ),
            )
        }
        compactNavigation = navigationScroll
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                buildReturnHeader(),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(layoutSpec.toolbarHeightDp),
                ),
            )
            addView(
                navigationScroll,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(layoutSpec.navigationRowHeightDp),
                ),
            )
            addView(
                buildWorkspace(),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )
        }
    }

    private fun buildReturnHeader(
        railContentWidth: Int? = null,
        title: String = context.getString(R.string.host_settings_title),
        onReturn: () -> Unit = { navigateBack() },
    ): View = LinearLayout(context).apply {
        id = R.id.host_settings_back
        contentDescription = context.getString(R.string.host_settings_return_previous)
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp((56 * controls.metrics.scale).toInt().coerceAtLeast(44))
        setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
        isFocusable = true
        background = hostSettingsStateBackground(context, android.graphics.Color.TRANSPARENT, palette.accentSurface, android.graphics.Color.TRANSPARENT, 8)
        val arrowSize = context.dp((28 * controls.metrics.scale).toInt().coerceAtLeast(20))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_dp_back)
            imageTintList = ColorStateList.valueOf(palette.primaryText)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(arrowSize, arrowSize))
        val gap = context.dp(8)
        val label = controls.text(title, 20f * controls.metrics.scale.coerceAtLeast(0.7f), palette.primaryText)
        val labelSpace = railContentWidth?.minus(paddingStart + paddingEnd + arrowSize + gap)
        if (labelSpace == null || Layout.getDesiredWidth(label.text, label.paint) <= labelSpace) {
            if (railContentWidth != null) label.isSingleLine = true
            addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = gap })
        } else {
            gravity = Gravity.CENTER
        }
        setOnClickListener { onReturn() }
    }

    private fun buildNavigation(vertical: Boolean): LinearLayout =
        LinearLayout(context).apply {
            id = R.id.host_settings_navigation
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            Category.entries.forEachIndexed { index, category ->
                addView(
                    navigationItem(category, vertical),
                    if (vertical) {
                        if (layoutSpec.usesIconOnlyNavigation) {
                            // A phone-width rail only carries glyphs, so equal-height rows would
                            // stretch each glyph across a third of the screen. Fixed rows stay
                            // compact and the spare height stays empty.
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                context.dp(layoutSpec.settingsMetrics.railRowHeightDp),
                            )
                        } else {
                            // The reference rail divides its height equally between the
                            // categories (weightSum=5). A weight keeps that proportion at every
                            // window height; minimumHeight keeps each row usable when short.
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                0,
                                1f,
                            ).apply {
                                minimumHeight =
                                    context.dp(layoutSpec.settingsMetrics.railRowHeightDp)
                            }
                        }
                    } else {
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            context.dp(layoutSpec.navigationRowHeightDp),
                        ).apply {
                            if (index > 0) marginStart = context.dp(layoutSpec.navigationGapDp)
                        }
                    },
                )
            }
        }

    private fun navigationItem(category: Category, vertical: Boolean): View {
        val selected = selectedCategory == category
        return LinearLayout(context).apply {
            val iconOnly = vertical && layoutSpec.usesIconOnlyNavigation
            // The reference rail stacks the icon above its label and centres both. Only the
            // icon-only rail keeps a single centred glyph.
            orientation =
                if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity =
                if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            isSelected = selected
            tag = category.name
            contentDescription = context.getString(category.titleResource)
            setPadding(
                context.dp(if (vertical) 0 else 14),
                context.dp(if (vertical) 6 else 0),
                context.dp(if (vertical) 0 else 14),
                context.dp(if (vertical) 6 else 0),
            )
            background = navigationBackground(selected)
            val iconSize = context.dp(
                if (vertical) controls.metrics.railIconDp else 24,
            )
            addView(
                ImageView(context).apply {
                    setImageResource(category.iconResource)
                    imageTintList = ColorStateList.valueOf(
                        if (selected) palette.accentSurfaceText else palette.secondaryText,
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(iconSize, iconSize),
            )
            if (!iconOnly) {
                val label = context.getString(category.titleResource)
                val labelSize = if (vertical) {
                    railLabelSize(layoutSpec)
                } else {
                    if (layoutSpec.isShortLandscape) 14f else 15f
                }
                val labelView = controls.text(
                    label,
                    labelSize,
                    if (selected) palette.accentSurfaceText else palette.primaryText,
                    bold = selected,
                ).apply {
                    gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    if (!vertical) {
                        minWidth = stableNavigationLabelWidth(this, label)
                    }
                }
                addView(
                    labelView,
                    LinearLayout.LayoutParams(
                        if (vertical) {
                            ViewGroup.LayoutParams.MATCH_PARENT
                        } else {
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        },
                        if (vertical) {
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        } else {
                            ViewGroup.LayoutParams.MATCH_PARENT
                        },
                    ).apply {
                        if (vertical) {
                            topMargin = context.dp(6)
                        } else {
                            marginStart = context.dp(if (layoutSpec.isShortLandscape) 7 else 10)
                        }
                    },
                )
            }
            setOnClickListener {
                if (selectedCategory != category) {
                    switchCategory(category)
                }
            }
        }
    }

    private fun stableNavigationLabelWidth(labelView: TextView, label: String): Int {
        val regularWidth = Paint(labelView.paint).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }.measureText(label)
        val selectedWidth = Paint(labelView.paint).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }.measureText(label)
        return kotlin.math.ceil(maxOf(regularWidth, selectedWidth).toDouble()).toInt()
    }

    private fun railLabelSize(spec: HostLayoutSpec): Float = (25f * spec.widthDp / 1920f).coerceIn(14f, 25f)

    private fun measuredLayoutSpec(width: Int, height: Int): HostLayoutSpec {
        val spec = context.hostLayoutSpec(width, height)
        val sample = TextView(context).apply { textSize = railLabelSize(spec) }
        val px = Category.entries.maxOf { stableNavigationLabelWidth(sample, context.getString(it.titleResource)) }
        val labelWidth = kotlin.math.ceil(px / context.resources.displayMetrics.density).toInt() + 20
        return spec.copy(railLabelWidthDp = labelWidth)
    }

    private fun switchCategory(category: Category) {
        if (category == selectedCategory) return
        captureScrollPositions()
        commands.settings(HostSettingsCommand.EndTransientInteraction)
        selectedCategory = category
        selectedGroupId = null
        refreshNavigationSelection()
        val list = groupList
        val detail = detailPane
        if (list != null && detail != null) {
            renderGroupList(list)
            renderDetailPane(detail)
        } else {
            replaceWorkspace()
        }
        restoreWorkspacePosition()
    }

    private fun refreshNavigationSelection() {
        val navigation = view.findViewById<LinearLayout>(R.id.host_settings_navigation) ?: return
        Category.entries.forEach { category ->
            navigation.findViewWithTag<LinearLayout>(category.name)?.let { item ->
                val selected = selectedCategory == category
                item.isSelected = selected
                item.background = navigationBackground(selected)
                (item.getChildAt(0) as? ImageView)?.imageTintList =
                    ColorStateList.valueOf(
                        if (selected) palette.accentSurfaceText else palette.secondaryText,
                    )
                (item.getChildAt(1) as? TextView)?.apply {
                    setTextColor(
                        if (selected) palette.accentSurfaceText else palette.primaryText,
                    )
                    typeface = Typeface.create(
                        if (selected) "sans-serif-medium" else "sans-serif",
                        Typeface.NORMAL,
                    )
                }
            }
        }
    }

    private fun navigationBackground(selected: Boolean): android.graphics.drawable.Drawable =
            hostSettingsStateBackground(
                context = context,
                normalColor = if (selected) palette.accentSurface else palette.navigation,
                focusedColor = palette.accentSurface,
                outlineColor = android.graphics.Color.TRANSPARENT,
                radiusDp = 8,
            )

    private fun replaceWorkspace() {
        val previous = workspace ?: run {
            rebuild()
            return
        }
        val parent = previous.parent as? ViewGroup ?: run {
            rebuild()
            return
        }
        val index = parent.indexOfChild(previous)
        val layoutParams = previous.layoutParams
        clearHostSettingsListeners(previous)
        parent.removeViewAt(index)
        parent.addView(buildWorkspace(), index, layoutParams)
    }

    private fun buildWorkspace(): ScrollView =
        ScrollView(context).apply {
            id = R.id.host_settings_workspace
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(palette.background)
            val content = hostSettingsWorkspaceContent(
                context = context,
                spec = layoutSpec,
                controls = controls,
            ) {
                currentGroups().forEach { it.render(this) }
                pages.enforceTransientEditLock(this)
                addConnectionEditNotice()
            }
            addView(content)
        }.also {
            workspace = it
            displayedDestination = ScrollDestination(selectedCategory)
        }

    private fun LinearLayout.addConnectionEditNotice() {
        val connection = state.connection
        val locked = connection.disconnectEnabled ||
            connection.phase in setOf(
                HostConnectionPhase.CONNECTING,
                HostConnectionPhase.STOPPING,
                HostConnectionPhase.CONNECTED,
            )
        if (!locked) return
        fun hasLockedControl(root: View): Boolean =
            (root.getTag(R.id.host_settings_session_edit_lock) == true &&
                !root.isEnabled &&
                (root is android.widget.CompoundButton ||
                    root is android.widget.Spinner ||
                    root is android.widget.EditText ||
                    root is android.widget.SeekBar ||
                    root is Button)) ||
                (root is ViewGroup &&
                    (0 until root.childCount).any { hasLockedControl(root.getChildAt(it)) })
        if (!hasLockedControl(this)) return
        val warning = palette.warning
        val fill = Color.argb(
            0x1F,
            Color.red(warning),
            Color.green(warning),
            Color.blue(warning),
        )
        val outline = Color.argb(
            0x66,
            Color.red(warning),
            Color.green(warning),
            Color.blue(warning),
        )
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_host_lock)
            imageTintList = ColorStateList.valueOf(warning)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                controls.text(
                    context.getString(R.string.host_settings_session_locked_title),
                    controls.metrics.titleSizeSp,
                    palette.primaryText,
                    bold = true,
                ),
            )
            addView(
                controls.text(
                    context.getString(R.string.host_settings_session_locked_body),
                    controls.metrics.noteSizeSp,
                    palette.secondaryText,
                ),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = context.dp(4) },
            )
        }
        val disconnect = Button(context).apply {
            text = context.getString(R.string.host_settings_disconnect)
            setTextColor(palette.danger)
            textSize = 15f
            isAllCaps = false
            letterSpacing = 0f
            minWidth = 0
            minHeight = context.dp(44)
            setPadding(context.dp(16), 0, context.dp(16), 0)
            stateListAnimator = null
            background = hostSettingsStateBackground(
                context,
                Color.TRANSPARENT,
                palette.accentSurface,
                palette.danger,
                8,
            )
            setOnClickListener {
                commands.connection(HostConnectionCommand.Disconnect)
            }
        }
        val card = LinearLayout(context).apply {
            id = R.id.host_settings_session_lock_notice
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
            background = hostSettingsStateBackground(context, fill, fill, outline, 10)
            addView(
                icon,
                LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply {
                    marginEnd = context.dp(12)
                },
            )
            addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(
                disconnect,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = context.dp(16) },
            )
        }
        addView(
            card,
            0,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = context.dp(8) },
        )
    }

    private fun captureScrollPositions() {
        (groupList?.getChildAt(0) as? ScrollView)?.let {
            groupListScrollByCategory[selectedCategory] = it.scrollY
        }
        scrollState.capture(
            destination = displayedDestination,
            navigationX = compactNavigation?.scrollX,
            workspaceY = workspace?.scrollY,
        )
    }

    private fun restoreScrollPositions() {
        val snapshot = scrollState.snapshot(displayedDestination)
        compactNavigation?.let { scroll ->
            scroll.post {
                if (compactNavigation !== scroll) return@post
                scroll.scrollTo(snapshot.navigationX, 0)
                val selected = scroll.findViewWithTag<View>(selectedCategory.name)
                    ?: return@post
                val contentWidth = scroll.getChildAt(0)?.width ?: 0
                scroll.scrollTo(
                    horizontalScrollToReveal(
                        currentScrollX = scroll.scrollX,
                        viewportWidth = scroll.width,
                        contentWidth = contentWidth,
                        itemLeft = selected.left,
                        itemRight = selected.right,
                    ),
                    0,
                )
            }
        }
        workspace?.let { scroll ->
            scroll.post {
                if (workspace === scroll) scroll.scrollTo(0, snapshot.workspaceY)
            }
        }
    }

    private fun restoreWorkspacePosition() {
        val snapshot = scrollState.snapshot(displayedDestination)
        workspace?.let { scroll ->
            scroll.post {
                if (workspace === scroll) scroll.scrollTo(0, snapshot.workspaceY)
            }
        }
    }

    private fun refreshDynamicContent() {
        view.findViewById<TextView>(R.id.host_settings_feedback)?.text =
            if (settingsModified) context.getString(R.string.host_settings_modified) else ""
        updateStatus(
            tag = HostSettingsDynamicView.CONNECTION_STATUS,
            value = state.connection.status,
            attention = state.connection.phase == HostConnectionPhase.FAILED,
        )
        view.findViewWithTag<TextView>(HostSettingsDynamicView.CONNECTION_DETAIL)
            ?.text = state.connection.detail
        updateStatus(
            tag = HostSettingsDynamicView.HOTSPOT_STATUS,
            value = state.hotspotSummary,
            attention = state.manualHotspotError != null,
        )
        pages.refreshProductDraft(view)
        pages.refreshProtocolDynamicContent(view)
        pages.refreshDaytimeRunningLight(view)
        pages.refreshMaintenance(view)
    }

    private fun updateStatus(
        tag: HostSettingsDynamicView,
        value: String,
        attention: Boolean,
    ) {
        val status = view.findViewWithTag<LinearLayout>(tag) ?: return
        (status.getChildAt(1) as? TextView)?.apply {
            text = value
            setTextColor(if (attention) palette.warning else palette.primaryText)
        }
    }

    private fun buildEditor(editorState: HostSafeAreaEditorUiState): View {
        val editors = linkedMapOf<Int, android.widget.EditText>()
        var resettingInsets = false
        fun updateInsets(area: com.geekplay.vehicle.DisplayArea) {
            val values = listOf(area.left, area.top, editorState.sourceSize.widthPixels - area.right, editorState.sourceSize.heightPixels - area.bottom)
            editors.forEach { (index, editor) ->
                if (!editor.hasFocus()) editor.setText(values[index].toString())
            }
        }
        val canvas = HostSafeAreaEditorView(context, palette.accent) { area ->
            editorState.onChange(area)
            updateInsets(area)
        }.also { safeAreaEditor = it }
        fun commit(index: Int) {
            val area = canvas.currentAreaForSource() ?: return
            val requested = editors[index]?.text?.toString()?.toIntOrNull() ?: return
            val width = editorState.sourceSize.widthPixels
            val height = editorState.sourceSize.heightPixels
            val next = when (index) {
                0 -> area.copy(left = requested.coerceIn(0, area.right - 1))
                1 -> area.copy(top = requested.coerceIn(0, area.bottom - 1))
                2 -> area.copy(right = (width - requested.coerceIn(0, width - area.left - 1)))
                else -> area.copy(bottom = (height - requested.coerceIn(0, height - area.top - 1)))
            }
            if (next != area) {
                canvas.setArea(next, editorState.sourceSize)
                editorState.onChange(next)
            }
            updateInsets(next)
        }
        canvas.onInteractionStarted = {
            editors.keys.filter { editors[it]?.hasFocus() == true }.forEach(::commit)
            canvas.requestFocus()
        }
        fun finish() {
            editors.keys.forEach(::commit)
            editorState.onClose()
        }
        finishEditor = ::finish
        val panelWidth = context.dp(minOf(900, layoutSpec.widthDp.toInt()).coerceAtLeast(1))
        val insetControls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
            setBackgroundColor(palette.surface)
            val labels = listOf(R.string.host_settings_area_left, R.string.host_settings_area_top, R.string.host_settings_area_right, R.string.host_settings_area_bottom)
            val sample = TextView(context).apply { textSize = controls.metrics.noteSizeSp }
            val fieldWidth = maxOf(context.dp(64), labels.maxOf { stableNavigationLabelWidth(sample, context.getString(it)) })
            val fieldWidths = (fieldWidth + context.dp(12)) * labels.size
            val columns = if (layoutSpec.fitsLandscapeColumns(panelWidth - paddingLeft - paddingRight, fieldWidths)) 4 else 2
            labels.chunked(columns).forEachIndexed { rowIndex, rowLabels ->
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    rowLabels.forEachIndexed { columnIndex, label ->
                        val index = rowIndex * columns + columnIndex
                        addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(controls.text(context.getString(label), controls.metrics.noteSizeSp, palette.secondaryText))
                            val editor = android.widget.EditText(context).apply {
                                contentDescription = context.getString(label)
                                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                                isSingleLine = true
                                textSize = controls.metrics.noteSizeSp
                                setTextColor(palette.primaryText)
                                minimumHeight = context.dp(44)
                                setOnFocusChangeListener { _, focused -> if (!focused && !resettingInsets) commit(index) }
                                setOnEditorActionListener { _, action, _ ->
                                    if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                                        commit(index)
                                        clearFocus()
                                        true
                                    } else false
                                }
                            }
                            editors[index] = editor
                            addView(editor)
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.dp(12) })
                    }
                })
            }
            addView(controls.action(context.getString(R.string.host_settings_area_full)) {
                val area = com.geekplay.vehicle.DisplayArea(0, 0, editorState.sourceSize.widthPixels, editorState.sourceSize.heightPixels)
                resettingInsets = true
                editors.values.forEach { it.clearFocus() }
                resettingInsets = false
                canvas.setArea(area, editorState.sourceSize)
                editorState.onChange(area)
                updateInsets(area)
            })
        }
        return FrameLayout(context).apply {
            setBackgroundColor(palette.background)
            addView(canvas, matchParent())
            addView(buildReturnHeader(title = context.getString(R.string.host_settings_safe_area), onReturn = ::finish),
                FrameLayout.LayoutParams(context.dp((layoutSpec.widthDp - 180).toInt().coerceIn(80, 240)), context.dp(56), Gravity.TOP or Gravity.START).apply {
                    leftMargin = context.dp(16); topMargin = context.dp(16)
                })
            addView(controls.action(context.getString(R.string.host_settings_done), primary = true, onClick = ::finish),
                FrameLayout.LayoutParams(context.dp(132), context.dp(56), Gravity.TOP or Gravity.END).apply {
                    rightMargin = context.dp(16); topMargin = context.dp(16)
                })
            addView(insetControls, FrameLayout.LayoutParams(
                panelWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = context.dp(16) })
            canvas.setArea(editorState.area, editorState.sourceSize)
            updateInsets(editorState.area)
        }
    }

    private fun matchParent(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
}
