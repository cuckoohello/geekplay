package com.geekplay.ui.geekplay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostConnectionPhase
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
import com.geekplay.ui.host.hostProductLogo
import com.geekplay.ui.host.hostSettingsDivider
import com.geekplay.ui.host.hostSettingsIconButton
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
    private val palette: HostSettingsPalette,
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
    )
    private var state = initialState
    private var selectedCategory = Category.CONNECTION
    private var selectedGroupId: String? = null
    private var groupList: LinearLayout? = null
    private var detailPane: FrameLayout? = null
    private var layoutSpec = context.hostLayoutSpec(
        context.resources.displayMetrics.widthPixels,
        context.resources.displayMetrics.heightPixels,
    )
    private var displayedDestination = ScrollDestination(selectedCategory)
    private var compactNavigation: HorizontalScrollView? = null
    private var workspace: ScrollView? = null
    private val scrollState = HostSettingsScrollState<ScrollDestination>()
    private var layoutRebuildPending = false
    private var safeAreaEditor: HostSafeAreaEditorView? = null
    private val draftController = HostSettingsDraftController(
        state = { state },
        publish = { state = it },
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
            if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                val next = context.hostLayoutSpec(width, height)
                val geometryChanged = next.layoutKey != layoutSpec.layoutKey
                layoutSpec = next
                if (geometryChanged) scheduleLayoutRebuild()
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
        if (structureChanged) {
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
        commands.settings(HostSettingsCommand.Save)
        return true
    }

    override fun close() {
        view.removeOnLayoutChangeListener(layoutListener)
        view.removeCallbacks(layoutRebuild)
        layoutRebuildPending = false
        clearHostSettingsListeners(view)
        safeAreaEditor = null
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
            setBackgroundColor(palette.navigation)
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
                            addView(buildBrandHeader(topBar = false))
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
                    metrics = layoutSpec.settingsMetrics,
                    selected = group.id == selected,
                    minimumHeightDp = layoutSpec.settingsMetrics.listRowHeightDp,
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
            addView(
                hostSettingsWorkspaceContent(
                    context = context,
                    spec = layoutSpec.detailPane(),
                    controls = controls,
                ) {
                    addConnectionEditNotice()
                    group.render(this)
                    pages.enforceTransientEditLock(this)
                },
            )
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
                    outlineColor = if (selected) palette.accent else android.graphics.Color.TRANSPARENT,
                    radiusDp = 8,
                )
                (row.getChildAt(0) as? TextView)?.apply {
                    setTextColor(
                        if (selected) palette.accentSurfaceText else palette.primaryText,
                    )
                    typeface = Typeface.create(
                        if (selected) "sans-serif-medium" else "sans-serif",
                        Typeface.NORMAL,
                    )
                }
                row.findViewById<TextView>(R.id.host_settings_group_note)?.setTextColor(
                    if (selected) palette.accentSurfaceText else palette.secondaryText,
                )
                (row.getChildAt(row.childCount - 1) as? ImageView)?.imageTintList =
                    ColorStateList.valueOf(
                        if (selected) palette.accentSurfaceText else palette.secondaryText,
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
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        workspace = scroll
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
                            addView(buildBrandHeader(topBar = false))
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
                buildBrandHeader(topBar = true),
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

    private fun buildBrandHeader(topBar: Boolean): View =
        LinearLayout(context).apply {
            val stackedHeader = !topBar && layoutSpec.railWidthDp < 128
            orientation =
                if (stackedHeader) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (stackedHeader) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(
                context.dp(if (topBar) 14 else 6),
                context.dp(if (layoutSpec.isShortLandscape) 2 else 6),
                context.dp(if (topBar) 12 else 6),
                context.dp(if (layoutSpec.isShortLandscape) 2 else 6),
            )
            // The product logo lives in the rail header at every window size, because the rail is
            // now the single persistent navigation chrome.
            addView(
                hostProductLogo(context, state.productIdentity.displayName),
                LinearLayout.LayoutParams(
                    context.dp(if (stackedHeader) 28 else 32),
                    context.dp(if (stackedHeader) 28 else 32),
                ),
            )
            if (!stackedHeader) {
                addView(
                    hostSettingsTitle(
                        context,
                        state.productIdentity.displayName,
                        palette.primaryText,
                        if (topBar) 18f else 17f,
                    ),
                    LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1f,
                    ).apply {
                        if (topBar) marginStart = context.dp(10)
                    },
                )
            }
            addView(
                hostSettingsIconButton(
                    context = context,
                    iconResource = R.drawable.ic_dp_back,
                    description = context.getString(R.string.host_settings_close),
                    palette = palette,
                ) { commands.settings(HostSettingsCommand.Save) },
                LinearLayout.LayoutParams(context.dp(44), context.dp(44)).apply {
                    if (stackedHeader) {
                        topMargin = context.dp(4)
                    } else {
                        marginStart = context.dp(6)
                    }
                },
            )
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
                if (vertical) layoutSpec.settingsMetrics.railIconDp else 24,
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
                    // Rail categories scale with the rail so a labelled rail never truncates.
                    (layoutSpec.railWidthDp * 0.2f).coerceIn(12f, 32f)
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
                    if (vertical) {
                        val available = context.dp(layoutSpec.railWidthDp - 20)
                        val required = stableNavigationLabelWidth(this, label)
                        if (required > available) {
                            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * available / required)
                        }
                    } else {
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

    private fun switchCategory(category: Category) {
        if (category == selectedCategory) return
        captureScrollPositions()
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
        if (layoutSpec.isUltraWide720Landscape) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(if (selected) palette.accentSurface else palette.navigation)
                if (selected) {
                    setStroke(context.dp(3), palette.accent)
                }
            }
        } else {
            hostSettingsStateBackground(
                context = context,
                normalColor = if (selected) palette.accentSurface else palette.navigation,
                focusedColor = palette.accentSurface,
                outlineColor = if (selected) palette.accent else palette.navigation,
                radiusDp = 8,
            )
        }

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
            addView(
                hostSettingsWorkspaceContent(
                    context = context,
                    spec = layoutSpec,
                    controls = controls,
                ) {
                    addConnectionEditNotice()
                    when (selectedCategory) {
                        Category.CONNECTION -> {
                            pages.addConnectionControl(this)
                        }
                        Category.DRIVING -> {
                            pages.addDriving(this)
                            pages.addLocation(this)
                        }
                        Category.DISPLAY ->
                            pages.addDisplay(this, includeAdvancedCodec = true)
                        Category.SOUND ->
                            pages.addAudio(this, includeAdvancedMapping = true)
                        Category.SYSTEM -> {
                            pages.addAppearance(this)
                            pages.addStartup(this)
                            pages.addIdentity(this)
                            pages.addDiagnostics(this)
                            pages.addLanguage(this)
                            pages.addAbout(this, includeExit = true)
                        }
                    }
                    pages.enforceTransientEditLock(this)
                }
            )
        }.also {
            workspace = it
            displayedDestination = ScrollDestination(selectedCategory)
        }

    private fun LinearLayout.addConnectionEditNotice() {
        if (state.connection.phase in setOf(HostConnectionPhase.CONNECTING, HostConnectionPhase.STOPPING)) {
            addView(controls.text(context.getString(R.string.host_settings_edits_locked), 16f, palette.secondaryText))
        }
    }

    private fun captureScrollPositions() {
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
        val editor = HostSafeAreaEditorView(context, palette.accent) { area ->
            editorState.onChange(area)
        }.also {
            safeAreaEditor = it
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val verticalPadding = (layoutSpec.toolbarHeightDp - 40).coerceAtLeast(0) / 2
            setPadding(
                context.dp(if (layoutSpec.isCompact) 12 else 18),
                context.dp(verticalPadding),
                context.dp(if (layoutSpec.isCompact) 12 else 18),
                context.dp(verticalPadding),
            )
            setBackgroundColor(palette.navigation)
            // The editor replaces the whole settings surface, so its header carries the same
            // product identity the rail header would otherwise show.
            addView(
                hostProductLogo(context, state.productIdentity.displayName),
                LinearLayout.LayoutParams(context.dp(32), context.dp(32)),
            )
            addView(
                hostSettingsTitle(
                    context,
                    context.getString(R.string.host_settings_safe_area),
                    palette.primaryText,
                    20f,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = context.dp(12)
                },
            )
            addView(
                hostSettingsIconButton(
                    context = context,
                    iconResource = R.drawable.ic_dp_back,
                    description = context.getString(R.string.host_settings_close),
                    palette = palette,
                ) { editorState.onClose() },
                LinearLayout.LayoutParams(context.dp(44), context.dp(44)),
            )
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            addView(
                header,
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
}
