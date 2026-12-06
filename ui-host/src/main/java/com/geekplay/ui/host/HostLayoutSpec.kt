package com.geekplay.ui.host

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

enum class HostOrientation {
    PORTRAIT,
    LANDSCAPE,
}

data class HostLayoutKey(
    val orientation: HostOrientation,
    val logicalWidthDp: Int,
    val usesVerticalNavigation: Boolean,
    val usesIconOnlyNavigation: Boolean,
    val usesTwoColumnContent: Boolean,
    val usesThreePaneContent: Boolean,
    val isCompact: Boolean,
    val isShortLandscape: Boolean,
    val isShortPortrait: Boolean,
    val isUltraWide720Landscape: Boolean,
    val railWidthDp: Int,
    val listPaneWidthDp: Int,
    val fontScale: Float,
)

/**
 * The shared row, type and action ladder for the settings surface.
 *
 * Every value is derived from the width the content actually owns, anchored on the reference
 * head-unit window (1920dp wide, 160dp rail, 360dp list, 1328dp content). A window that owns less width gets a
 * proportionally smaller ladder instead of a second, unrelated compact style, so the same
 * information architecture survives from a 1920x720 head unit down to a phone.
 */
data class HostSettingsMetrics(
    /** Fraction of the reference content width this surface owns, clamped to a legible range. */
    val scale: Float,
    /** Two-line settings row (label + description). */
    val rowHeightDp: Int,
    /** Single-line settings row (label only). */
    val slimRowHeightDp: Int,
    /** Group-list row: title, right-aligned note, chevron. */
    val listRowHeightDp: Int,
    /** Row label and group-list title. */
    val titleSizeSp: Float,
    /** Row description and group-list note: one step below the title. */
    val noteSizeSp: Float,
    /** Section (group) heading. */
    val sectionTitleSizeSp: Float,
    /** Fixed-width action button. */
    val actionWidthDp: Int,
    val actionHeightDp: Int,
    /** Rail category row; equal-height rows fill the rail like the reference weightSum. */
    val railRowHeightDp: Int,
    val railIconDp: Int,
) {
    companion object {
        const val REFERENCE_CONTENT_WIDTH_DP = 1_328f
        const val REFERENCE_ROW_HEIGHT_DP = 96
        const val REFERENCE_SLIM_ROW_HEIGHT_DP = 80
        const val REFERENCE_LIST_ROW_HEIGHT_DP = 100
        const val REFERENCE_TITLE_SP = 28f
        const val REFERENCE_NOTE_SP = 22f
        const val REFERENCE_SECTION_TITLE_SP = 32f
        const val REFERENCE_ACTION_WIDTH_DP = 258
        const val REFERENCE_ACTION_HEIGHT_DP = 62
        const val REFERENCE_RAIL_ROW_HEIGHT_DP = 144
        const val REFERENCE_RAIL_ICON_DP = 28
        const val MIN_SCALE = 0.5f

        fun of(contentWidthDp: Float, heightDp: Float, railWidthDp: Int): HostSettingsMetrics {
            val scale = (contentWidthDp / REFERENCE_CONTENT_WIDTH_DP)
                .coerceIn(MIN_SCALE, 1f)
            // A rail row only needs a floor: the rows then share the remaining rail height by
            // weight, so five categories always fit without the last one scrolling out of reach.
            val railRow = if (heightDp < 400f) 44 else 56
            return HostSettingsMetrics(
                scale = scale,
                rowHeightDp = (REFERENCE_ROW_HEIGHT_DP * scale).toInt().coerceAtLeast(56),
                slimRowHeightDp = (REFERENCE_SLIM_ROW_HEIGHT_DP * scale).toInt().coerceAtLeast(44),
                listRowHeightDp = (REFERENCE_LIST_ROW_HEIGHT_DP * scale).toInt().coerceAtLeast(48),
                titleSizeSp = (REFERENCE_TITLE_SP * scale).coerceAtLeast(14f),
                noteSizeSp = (REFERENCE_NOTE_SP * scale).coerceAtLeast(11f),
                sectionTitleSizeSp = (REFERENCE_SECTION_TITLE_SP * scale).coerceAtLeast(15f),
                actionWidthDp = (REFERENCE_ACTION_WIDTH_DP * scale).toInt().coerceAtLeast(132),
                actionHeightDp = (REFERENCE_ACTION_HEIGHT_DP * scale).toInt().coerceAtLeast(44),
                railRowHeightDp = railRow,
                railIconDp = (REFERENCE_RAIL_ICON_DP * scale).roundToInt().coerceAtLeast(16),
            )
        }
    }
}

data class HostWaitingTypography(
    val brandSizeSp: Float,
    val statusSizeSp: Float,
    val stageSizeSp: Float,
    val descriptionSizeSp: Float,
    val actionSizeSp: Float,
    val stepNumberSizeSp: Float,
    val stepLabelSizeSp: Float,
)

data class HostLayoutSpec(
    val orientation: HostOrientation,
    val widthDp: Float,
    val heightDp: Float,
    /**
     * Set when this spec describes the detail pane of the three-pane layout.
     *
     * The detail pane is a bounded region inside a wider window, so it must not re-derive a
     * multi-column layout from the window width: its rows would then be laid out for a width they
     * do not own and would overflow their parent.
     */
    val isDetailPane: Boolean = false,
    val fontScale: Float = 1f,
    val railLabelWidthDp: Int = 96,
) {
    val isPortrait: Boolean
        get() = orientation == HostOrientation.PORTRAIT

    val isLandscape: Boolean
        get() = orientation == HostOrientation.LANDSCAPE

    val shortSideDp: Float get() = minOf(widthDp, heightDp)

    fun fitsLandscapeColumns(availableWidthPx: Int, requiredWidthPx: Int): Boolean =
        isLandscape && availableWidthPx >= requiredWidthPx

    /**
     * The settings surface always keeps one persistent vertical category rail.
     *
     * The reference head-unit settings screen is a fixed rail plus a workspace; a second,
     * horizontally scrolling tab layout would be a different information architecture rather than
     * the same screen at another size. Narrow windows therefore shrink the rail and drop its
     * labels instead of replacing it.
     */
    val usesVerticalNavigation: Boolean
        get() = true

    /**
     * Icon-only rail. True whenever the scaled rail is too narrow to hold a category label, which
     * covers phones, short landscapes and any window below roughly 1160dp.
     */
    val usesIconOnlyNavigation: Boolean
        get() = railWidthDp < railLabelWidthDp

    val isCompact: Boolean
        get() = widthDp < MEDIUM_WIDTH_DP || heightDp < MEDIUM_HEIGHT_DP

    val isShortLandscape: Boolean
        get() = isLandscape && heightDp < MEDIUM_HEIGHT_DP

    val isShortPortrait: Boolean
        get() = isPortrait && heightDp < SHORT_PORTRAIT_HEIGHT_DP

    /**
     * Rail width scaled from the reference 160dp rail at a 1920dp window, with a touch-safe floor.
     *
     * 8.3% of the window keeps the rail visually proportional on every head unit, while the floor
     * keeps it usable on a phone. The cap prevents an ultra-wide display from wasting space.
     */
    val railWidthDp: Int
        get() {
            // Tablets and head units keep a labelled rail; only phone-width windows fall back to
            // icons, because a labelled 72dp rail would truncate every category name.
            val minimum = if (railLabelWidthDp <= MAX_RAIL_WIDTH_DP && widthDp - railLabelWidthDp >= MIN_LABELLED_WORKSPACE_DP) {
                maxOf(ICON_ONLY_RAIL_WIDTH_DP, railLabelWidthDp)
            } else {
                ICON_ONLY_RAIL_WIDTH_DP
            }
            return (widthDp * RAIL_WIDTH_FRACTION)
                .roundToInt()
                .coerceIn(minimum, MAX_RAIL_WIDTH_DP)
        }

    private val expandedContentWidthDp: Float
        get() = widthDp - railWidthDp - EXPANDED_CONTENT_PADDING_DP * 2

    val usesTwoColumnContent: Boolean
        get() = !isDetailPane && expandedContentWidthDp >= TWO_COLUMN_CONTENT_WIDTH_DP

    private val maxFittingGroupListWidthDp: Int
        get() = (widthDp - railWidthDp - PANE_DIVIDERS_WIDTH_DP - DETAIL_MIN_PANE_WIDTH_DP).toInt()

    /**
     * Three-pane content appears only when the detail pane can still hold a full settings row.
     *
     * The threshold is derived from the detail pane's own requirement instead of a magic window
     * width: a narrower window falls back to a single workspace rather than squeezing both panes.
     */
    val usesThreePaneContent: Boolean
        get() =
            !isDetailPane && isLandscape && maxFittingGroupListWidthDp >= GROUP_LIST_MIN_WIDTH_DP

    /** Group list width, scaled from the 360dp reference. */
    val listPaneWidthDp: Int
        get() =
            when {
                !usesThreePaneContent -> 0
                else -> (widthDp * GROUP_LIST_WIDTH_FRACTION)
                    .roundToInt()
                    .coerceIn(
                        GROUP_LIST_MIN_WIDTH_DP,
                        minOf(GROUP_LIST_MAX_WIDTH_DP, maxFittingGroupListWidthDp),
                    )
            }

    /** Detail pane width after the rail and the group list. */
    val detailPaneWidthDp: Int
        get() = if (usesThreePaneContent) {
            (widthDp - railWidthDp - listPaneWidthDp - PANE_DIVIDERS_WIDTH_DP).roundToInt()
        } else {
            0
        }

    val settingsWorkspaceWidthDp: Float
        get() = widthDp - if (isDetailPane) 0 else railWidthDp

    /**
     * The same window facts, narrowed to the detail pane of the three-pane layout.
     *
     * Content rendered with this spec sizes itself to the pane it actually lives in. The pane keeps
     * the window orientation and system-bar policy but always lays its own rows out in one column.
     */
    fun detailPane(): HostLayoutSpec =
        HostLayoutSpec(
            orientation = orientation,
            widthDp = detailPaneWidthDp.toFloat(),
            heightDp = heightDp,
            isDetailPane = true,
            fontScale = fontScale,
        )

    /**
     * Row, type and action ladder for this surface.
     *
     * A detail pane owns only its own column, so it derives the ladder from that column rather than
     * from the whole window.
     */
    val settingsMetrics: HostSettingsMetrics
        get() = HostSettingsMetrics.of(
            contentWidthDp = settingsWorkspaceWidthDp - contentHorizontalPaddingDp * 2,
            heightDp = heightDp,
            railWidthDp = railWidthDp,
        )

    val navigationRowHeightDp: Int
        get() = when {
            isUltraWide720Landscape -> 56
            isShortLandscape -> 48
            else -> 54
        }

    val navigationGapDp: Int
        get() = if (isUltraWide720Landscape) 0 else if (isShortLandscape) 2 else 6

    val toolbarHeightDp: Int
        get() = if (isCompact) 56 else 68

    val actionBarHeightDp: Int
        get() = if (isCompact) 56 else 64

    val contentHorizontalPaddingDp: Int
        get() = when {
            isDetailPane -> (36 * widthDp / (HostSettingsMetrics.REFERENCE_CONTENT_WIDTH_DP + 72)).roundToInt().coerceIn(18, 36)
            usesTwoColumnContent -> EXPANDED_CONTENT_PADDING_DP
            isShortLandscape -> 16
            isCompact -> 14
            else -> 24
        }

    val contentVerticalPaddingDp: Int
        get() = if (isDetailPane) (18 * widthDp / (HostSettingsMetrics.REFERENCE_CONTENT_WIDTH_DP + 72)).roundToInt().coerceIn(9, 18)
            else if (isUltraWide720Landscape) 14 else if (isCompact) 12 else 18

    /** Usable window geometry, including the space lost to visible system bars. */
    val isUltraWide720Landscape: Boolean
        get() =
            isLandscape &&
                widthDp >= 1_800f &&
                heightDp in 640f..760f

    fun waitingTypography(requiresAttention: Boolean): HostWaitingTypography =
        when {
            isShortPortrait -> HostWaitingTypography(
                brandSizeSp = 17f,
                statusSizeSp = 12f,
                stageSizeSp = if (requiresAttention) 19f else 22f,
                descriptionSizeSp = 13f,
                actionSizeSp = 15f,
                stepNumberSizeSp = 12f,
                stepLabelSizeSp = 10f,
            )
            isPortrait -> HostWaitingTypography(
                brandSizeSp = 19f,
                statusSizeSp = 13f,
                stageSizeSp = if (requiresAttention) 23f else 24f,
                descriptionSizeSp = 15f,
                actionSizeSp = 17f,
                stepNumberSizeSp = 13f,
                stepLabelSizeSp = 12f,
            )
            isShortLandscape -> HostWaitingTypography(
                brandSizeSp = 18f,
                statusSizeSp = 13f,
                stageSizeSp = if (requiresAttention) 19f else 26f,
                descriptionSizeSp = 14f,
                actionSizeSp = 15f,
                stepNumberSizeSp = 12f,
                stepLabelSizeSp = 11f,
            )
            else -> HostWaitingTypography(
                brandSizeSp = 19f,
                statusSizeSp = 14f,
                stageSizeSp = if (requiresAttention) 26f else 30f,
                descriptionSizeSp = 16f,
                actionSizeSp = 17f,
                stepNumberSizeSp = 13f,
                stepLabelSizeSp = 12f,
            )
        }

    val layoutKey: HostLayoutKey
        get() = HostLayoutKey(
            orientation = orientation,
            logicalWidthDp = widthDp.roundToInt(),
            usesVerticalNavigation = usesVerticalNavigation,
            usesIconOnlyNavigation = usesIconOnlyNavigation,
            usesTwoColumnContent = usesTwoColumnContent,
            usesThreePaneContent = usesThreePaneContent,
            isCompact = isCompact,
            isShortLandscape = isShortLandscape,
            isShortPortrait = isShortPortrait,
            isUltraWide720Landscape = isUltraWide720Landscape,
            railWidthDp = railWidthDp,
            listPaneWidthDp = listPaneWidthDp,
            fontScale = fontScale,
        )

    companion object {
        private const val MEDIUM_WIDTH_DP = 600f
        private const val MEDIUM_HEIGHT_DP = 480f
        private const val SHORT_PORTRAIT_HEIGHT_DP = 560f
        /** A labelled rail must leave enough workspace for an ordinary settings row. */
        private const val MIN_LABELLED_WORKSPACE_DP = 504
        /** Reference rail is 160dp of a 1920dp window. */
        private const val RAIL_WIDTH_FRACTION = 0.0833f
        private const val ICON_ONLY_RAIL_WIDTH_DP = 72
        private const val MAX_RAIL_WIDTH_DP = 160
        private const val EXPANDED_CONTENT_PADDING_DP = 28
        private const val TWO_COLUMN_CONTENT_WIDTH_DP = 976f

        /** The minimum detail width keeps a full label and control usable. */
        private const val DETAIL_MIN_PANE_WIDTH_DP = 600f
        private const val PANE_DIVIDERS_WIDTH_DP = 2
        /** 360dp of 1920dp, leaving most of the window to the actual controls. */
        private const val GROUP_LIST_WIDTH_FRACTION = 0.1875f
        private const val GROUP_LIST_MIN_WIDTH_DP = 240
        private const val GROUP_LIST_MAX_WIDTH_DP = 360


        fun resolve(
            widthPixels: Int,
            heightPixels: Int,
            density: Float,
            fontScale: Float = 1f,
        ): HostLayoutSpec {
            val safeDensity = density.coerceAtLeast(0.1f)
            val widthDp = widthPixels.coerceAtLeast(0) / safeDensity
            val heightDp = heightPixels.coerceAtLeast(0) / safeDensity
            val orientation =
                if (widthPixels <= heightPixels) {
                    HostOrientation.PORTRAIT
                } else {
                    HostOrientation.LANDSCAPE
                }
            return HostLayoutSpec(
                orientation = orientation,
                widthDp = widthDp,
                heightDp = heightDp,
                fontScale = fontScale,
            )
        }
    }
}

fun Context.hostLayoutSpec(
    widthPixels: Int,
    heightPixels: Int,
): HostLayoutSpec =
    HostLayoutSpec.resolve(
        widthPixels = widthPixels,
        heightPixels = heightPixels,
        density = resources.displayMetrics.density,
        fontScale = resources.configuration.fontScale,
    )

/** The attached window is authoritative for dialogs, including insets and keyboard occlusion. */
internal fun Context.hostVisibleWindowSize(): Pair<Int, Int> {
    val content = hostContentView()
    val metrics = resources.displayMetrics
    if (content != null && content.width > 0 && content.height > 0) {
        val frame = Rect()
        content.getWindowVisibleDisplayFrame(frame)
        return minOf(content.width, frame.width().takeIf { it > 0 } ?: content.width) to
            minOf(content.height, frame.height().takeIf { it > 0 } ?: content.height)
    }
    return metrics.widthPixels to metrics.heightPixels
}

internal fun Context.hostDialogWidth(maxWidthDp: Int, marginsDp: Int): Int =
    minOf(dp(maxWidthDp), hostVisibleWindowSize().first - dp(marginsDp)).coerceAtLeast(1)

internal fun Dialog.fitHostWindowWidth(context: Context, maxWidthDp: Int, marginsDp: Int) {
    val dialogWindow = window ?: return
    fun update() {
        val width = context.hostDialogWidth(maxWidthDp, marginsDp)
        if (dialogWindow.attributes.width != width) dialogWindow.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    update()
    val anchor = context.hostContentView() ?: return
    val listener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
            update()
            dialogWindow.decorView.requestLayout()
        }
    }
    anchor.addOnLayoutChangeListener(listener)
    dialogWindow.decorView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            anchor.removeOnLayoutChangeListener(listener)
            view.removeOnAttachStateChangeListener(this)
        }
    })
}

private fun Context.hostContentView(): View? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }
    .filterIsInstance<Activity>().firstOrNull()?.findViewById(android.R.id.content)
