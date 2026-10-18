package com.geekplay.ui.geekplay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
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
import com.geekplay.ui.host.HostSettingsPages
import com.geekplay.ui.host.HostSettingsCommand
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCatalog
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
    private val uiCatalog: HostUiCatalog,
    private val palette: HostSettingsPalette,
    private val commands: HostCommandCallbacks,
    persistChanges: Boolean,
) : HostSettingsView {
    private enum class Category(
        val titleResource: Int,
        val iconResource: Int,
    ) {
        CONNECTION(R.string.host_settings_category_connection, R.drawable.ic_settings_connection),
        DRIVING(R.string.host_settings_category_driving, R.drawable.ic_settings_driving),
        DISPLAY(R.string.host_settings_category_display, R.drawable.ic_settings_display),
        SOUND(R.string.host_settings_category_sound, R.drawable.ic_settings_audio),
        SYSTEM(R.string.host_settings_category_system, R.drawable.ic_settings),
    }

    private val controls = HostSettingsControls(context, palette)
    private var state = initialState
    private var selectedCategory = Category.CONNECTION
    private var layoutSpec = context.hostLayoutSpec(
        context.resources.displayMetrics.widthPixels,
        context.resources.displayMetrics.heightPixels,
    )
    private var displayedCategory = selectedCategory
    private var compactNavigation: HorizontalScrollView? = null
    private var workspace: ScrollView? = null
    private val scrollState = HostSettingsScrollState<Category>()
    private var layoutRebuildPending = false
    private var safeAreaEditor: HostSafeAreaEditorView? = null
    private val draftController = HostSettingsDraftController(
        state = { state },
        publish = { state = it },
        commands = commands,
        persistChanges = persistChanges,
    )
    override val view = FrameLayout(context).apply {
        setBackgroundColor(palette.background)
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

    override fun navigationDestination(): String = selectedCategory.name

    override fun restoreNavigationDestination(destination: String?) {
        val restored = Category.entries.firstOrNull { it.name == destination } ?: return
        if (restored != selectedCategory) {
            selectedCategory = restored
            rebuild()
        }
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
        safeAreaEditor = null
        val editor = state.protocolUiState.editor
        if (editor != null) {
            view.addView(buildEditor(editor), matchParent())
        } else {
            view.addView(
                if (layoutSpec.usesVerticalNavigation) {
                    buildWideSettings()
                } else {
                    buildCompactSettings()
                },
                matchParent(),
            )
        }
        restoreScrollPositions()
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
                                context.dp(if (layoutSpec.isShortLandscape) 6 else 10),
                                context.dp(if (layoutSpec.isShortLandscape) 4 else 12),
                                context.dp(if (layoutSpec.isShortLandscape) 6 else 10),
                                context.dp(if (layoutSpec.isShortLandscape) 4 else 10),
                            )
                            setBackgroundColor(palette.navigation)
                            addView(buildBrandHeader(topBar = false))
                            addView(
                                ScrollView(context).apply {
                                    isFillViewport = false
                                    addView(navigation)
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
            val iconOnly = !topBar && layoutSpec.usesIconOnlyNavigation
            orientation =
                if (iconOnly) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (iconOnly) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(
                context.dp(if (topBar) 14 else 6),
                context.dp(if (layoutSpec.isShortLandscape) 2 else 6),
                context.dp(if (topBar) 12 else 6),
                context.dp(if (layoutSpec.isShortLandscape) 2 else 6),
            )
            if (topBar) {
                addView(
                    hostProductLogo(context, state.productIdentity.displayName),
                    LinearLayout.LayoutParams(context.dp(32), context.dp(32)),
                )
            }
            if (!iconOnly) {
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
                    if (iconOnly) {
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
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            context.dp(layoutSpec.navigationRowHeightDp),
                        ).apply {
                            if (index > 0) topMargin = context.dp(layoutSpec.navigationGapDp)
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
            orientation = LinearLayout.HORIZONTAL
            gravity = if (iconOnly) Gravity.CENTER else Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            isSelected = selected
            tag = category.name
            contentDescription = context.getString(category.titleResource)
            val endPadding = when {
                iconOnly -> 0
                vertical -> 8
                else -> 14
            }
            setPadding(
                context.dp(
                    when {
                        iconOnly -> 0
                        !vertical -> 14
                        layoutSpec.isShortLandscape -> 7
                        else -> 10
                    },
                ),
                0,
                context.dp(endPadding),
                0,
            )
            background = hostSettingsStateBackground(
                context = context,
                normalColor = if (selected) palette.accentSurface else palette.navigation,
                focusedColor = palette.accentSurface,
                outlineColor = if (selected) palette.accent else palette.navigation,
                radiusDp = 8,
            )
            addView(
                ImageView(context).apply {
                    setImageResource(category.iconResource)
                    imageTintList = ColorStateList.valueOf(
                        if (selected) palette.accentSurfaceText else palette.secondaryText,
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(context.dp(24), context.dp(24)),
            )
            if (!iconOnly) {
                val label = context.getString(category.titleResource)
                val labelView = controls.text(
                    label,
                    if (layoutSpec.isShortLandscape) 14f else 15f,
                    if (selected) palette.accentSurfaceText else palette.primaryText,
                    bold = selected,
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    maxLines = 1
                    if (!vertical) {
                        minWidth = stableNavigationLabelWidth(this, label)
                    }
                }
                addView(
                    labelView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ).apply {
                        marginStart = context.dp(if (layoutSpec.isShortLandscape) 7 else 10)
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
        captureScrollPositions()
        selectedCategory = category
        refreshNavigationSelection()
        replaceWorkspace()
        restoreWorkspacePosition()
    }

    private fun refreshNavigationSelection() {
        val navigation = view.findViewById<LinearLayout>(R.id.host_settings_navigation) ?: return
        Category.entries.forEach { category ->
            navigation.findViewWithTag<LinearLayout>(category.name)?.let { item ->
                val selected = selectedCategory == category
                item.isSelected = selected
                item.background = hostSettingsStateBackground(
                    context = context,
                    normalColor =
                        if (selected) palette.accentSurface else palette.navigation,
                    focusedColor = palette.accentSurface,
                    outlineColor = if (selected) palette.accent else palette.navigation,
                    radiusDp = 8,
                )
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
            val (title, subtitle) = categoryCopy(selectedCategory)
            addView(
                hostSettingsWorkspaceContent(
                    context = context,
                    spec = layoutSpec,
                    controls = controls,
                    title = title,
                    subtitle = subtitle,
                ) {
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
                }
            )
        }.also {
            workspace = it
            displayedCategory = selectedCategory
        }

    private fun captureScrollPositions() {
        scrollState.capture(
            destination = displayedCategory,
            navigationX = compactNavigation?.scrollX,
            workspaceY = workspace?.scrollY,
        )
    }

    private fun restoreScrollPositions() {
        val snapshot = scrollState.snapshot(selectedCategory)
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
        val snapshot = scrollState.snapshot(selectedCategory)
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

    private fun categoryCopy(category: Category): Pair<String, String> =
        context.getString(category.titleResource) to context.getString(
            when (category) {
                Category.CONNECTION -> R.string.host_settings_summary_connection
                Category.DRIVING -> R.string.host_settings_summary_driving
                Category.DISPLAY -> R.string.host_settings_summary_display
                Category.SOUND -> R.string.host_settings_summary_sound
                Category.SYSTEM -> R.string.host_settings_summary_system
            },
        )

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
            if (layoutSpec.isPortrait) {
                addView(
                    hostProductLogo(context, state.productIdentity.displayName),
                    LinearLayout.LayoutParams(context.dp(32), context.dp(32)),
                )
            }
            addView(
                hostSettingsTitle(
                    context,
                    context.getString(R.string.host_settings_safe_area),
                    palette.primaryText,
                    20f,
                ),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (layoutSpec.isPortrait) marginStart = context.dp(12)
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
