package com.geekplay.ui.host

import android.content.Context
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
    val isCompact: Boolean,
    val isShortLandscape: Boolean,
    val isShortPortrait: Boolean,
    val railWidthDp: Int,
)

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
) {
    val isPortrait: Boolean
        get() = orientation == HostOrientation.PORTRAIT

    val isLandscape: Boolean
        get() = orientation == HostOrientation.LANDSCAPE

    val usesVerticalNavigation: Boolean
        get() = isLandscape || widthDp >= MEDIUM_WIDTH_DP

    val usesIconOnlyNavigation: Boolean
        get() =
            isLandscape &&
                (isShortLandscape || widthDp < ICON_ONLY_LANDSCAPE_WIDTH_DP)

    val isCompact: Boolean
        get() = widthDp < MEDIUM_WIDTH_DP || heightDp < MEDIUM_HEIGHT_DP

    val isShortLandscape: Boolean
        get() = isLandscape && heightDp < MEDIUM_HEIGHT_DP

    val isShortPortrait: Boolean
        get() = isPortrait && heightDp < SHORT_PORTRAIT_HEIGHT_DP

    val railWidthDp: Int
        get() = when {
            !usesVerticalNavigation -> 0
            usesIconOnlyNavigation -> ICON_ONLY_RAIL_WIDTH_DP
            isShortLandscape ->
                (widthDp * 0.21f).roundToInt().coerceIn(120, 136)
            else ->
                (widthDp * 0.14f).roundToInt().coerceIn(160, 200)
        }

    private val expandedContentWidthDp: Float
        get() = widthDp - railWidthDp - EXPANDED_CONTENT_PADDING_DP * 2

    val usesTwoColumnContent: Boolean
        get() = expandedContentWidthDp >= TWO_COLUMN_CONTENT_WIDTH_DP

    val navigationRowHeightDp: Int
        get() = if (isShortLandscape) 48 else 54

    val navigationGapDp: Int
        get() = if (isShortLandscape) 2 else 6

    val toolbarHeightDp: Int
        get() = if (isCompact) 56 else 68

    val actionBarHeightDp: Int
        get() = if (isCompact) 56 else 64

    val contentHorizontalPaddingDp: Int
        get() = when {
            usesTwoColumnContent -> EXPANDED_CONTENT_PADDING_DP
            isShortLandscape -> 16
            isCompact -> 14
            else -> 24
        }

    val contentVerticalPaddingDp: Int
        get() = if (isCompact) 12 else 18

    val pageTitleSizeSp: Float
        get() = when {
            isShortLandscape -> 24f
            isCompact -> 26f
            usesTwoColumnContent -> 30f
            else -> 28f
        }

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
            isCompact = isCompact,
            isShortLandscape = isShortLandscape,
            isShortPortrait = isShortPortrait,
            railWidthDp = railWidthDp,
        )

    companion object {
        private const val MEDIUM_WIDTH_DP = 600f
        private const val MEDIUM_HEIGHT_DP = 480f
        private const val SHORT_PORTRAIT_HEIGHT_DP = 560f
        private const val ICON_ONLY_LANDSCAPE_WIDTH_DP = 520f
        private const val ICON_ONLY_RAIL_WIDTH_DP = 72
        private const val EXPANDED_CONTENT_PADDING_DP = 28
        private const val TWO_COLUMN_CONTENT_WIDTH_DP = 976f

        fun resolve(
            widthPixels: Int,
            heightPixels: Int,
            density: Float,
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
            return HostLayoutSpec(orientation, widthDp, heightDp)
        }
    }
}

fun Context.hostLayoutSpec(widthPixels: Int, heightPixels: Int): HostLayoutSpec =
    HostLayoutSpec.resolve(
        widthPixels = widthPixels,
        heightPixels = heightPixels,
        density = resources.displayMetrics.density,
    )
