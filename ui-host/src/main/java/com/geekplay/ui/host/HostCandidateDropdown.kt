package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.CheckedTextView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat

fun hostCandidateDropdown(
    context: Context,
    palette: HostSettingsPalette,
    candidates: List<HostWirelessProjectionCandidate>,
    selectedCandidateId: String?,
    selectionEnabled: Boolean,
    onSelected: (String) -> Unit,
): Spinner = Spinner(context).apply {
    tag = HOST_CANDIDATE_DROPDOWN_TAG
    contentDescription = context.getString(R.string.host_ui_choose_wireless_device)
    isFocusable = true
    applyHostDropdownPopup(context, palette)
    bindHostCandidateDropdown(
        palette = palette,
        candidates = candidates,
        selectedCandidateId = selectedCandidateId,
        selectionEnabled = selectionEnabled,
        onSelected = onSelected,
    )
}

internal fun Spinner.applyHostDropdownPopup(
    context: Context,
    palette: HostSettingsPalette,
) {
    setPopupBackgroundDrawable(hostRoundedBackground(
        context = context,
        color = palette.surfaceElevated,
        radiusDp = 12,
        strokeColor = palette.outline,
    ))
    dropDownVerticalOffset = context.dp(4)
}

fun Spinner.bindHostCandidateDropdown(
    palette: HostSettingsPalette,
    candidates: List<HostWirelessProjectionCandidate>,
    selectedCandidateId: String?,
    selectionEnabled: Boolean,
    onSelected: (String) -> Unit,
) {
    require(candidates.isNotEmpty())
    val effectiveSelectedCandidateId =
        selectedCandidateId?.takeIf { selected ->
            candidates.any { it.id == selected }
        } ?: candidates.singleOrNull()?.id
    val entries: List<Pair<String?, String>> =
        if (effectiveSelectedCandidateId == null && candidates.size > 1) {
            listOf(null to context.getString(R.string.host_ui_select_a_device)) +
                candidates.map { it.id to it.dropdownLabel() }
        } else {
            candidates.map { it.id to it.dropdownLabel() }
        }
    val selectedIndex = entries.indexOfFirst { it.first == effectiveSelectedCandidateId }
        .takeIf { it >= 0 }
        ?: 0
    var activeCandidateId = entries[selectedIndex].first
    onItemSelectedListener = null
    isEnabled = selectionEnabled && candidates.size > 1
    alpha = if (isEnabled) 1f else 0.72f
    background =
        if (candidates.size > 1) {
            hostCandidateDropdownBackground(palette)
        } else {
            hostSettingsStateBackground(
                context = context,
                normalColor = palette.surfaceElevated,
                focusedColor = palette.accentSurface,
                outlineColor = palette.outline,
                radiusDp = 12,
            )
        }
    adapter = object : ArrayAdapter<String>(
        context,
        android.R.layout.simple_spinner_dropdown_item,
        entries.map(Pair<String?, String>::second),
    ) {
        override fun getView(
            position: Int,
            convertView: View?,
            parent: ViewGroup,
        ): View = style(
            super.getView(position, convertView, parent),
            position = position,
            selectedView = true,
        )

        override fun getDropDownView(
            position: Int,
            convertView: View?,
            parent: ViewGroup,
        ): View = style(
            super.getDropDownView(position, convertView, parent),
            position = position,
            selectedView = false,
        )

        private fun style(
            view: View,
            position: Int,
            selectedView: Boolean,
        ): View = view.apply {
            val selected = !selectedView && position == selectedIndex
            (this as? TextView)?.apply {
                setTextColor(if (selected) palette.accentSurfaceText else palette.primaryText)
                val compactLandscape =
                    context.resources.configuration.orientation ==
                        android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                        context.resources.configuration.screenHeightDp <= 440
                textSize = if (compactLandscape) 13f else 15f
                typeface = Typeface.create(
                    "sans-serif",
                    if (selected) Typeface.BOLD else Typeface.NORMAL,
                )
                setPadding(
                    context.dp(if (compactLandscape) 10 else 16),
                    0,
                    context.dp(
                        if (selectedView) {
                            if (compactLandscape) 44 else 52
                        } else {
                            if (compactLandscape) 10 else 16
                        },
                    ),
                    0,
                )
                maxLines = if (compactLandscape) 1 else 2
                if (compactLandscape) {
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                gravity = Gravity.CENTER_VERTICAL
            }
            if (!selectedView) {
                val height = context.dp(48)
                minimumHeight = height
                layoutParams = AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    height,
                )
            }
            setBackgroundColor(when {
                selectedView -> Color.TRANSPARENT
                selected -> palette.accentSurface
                else -> palette.surfaceElevated
            })
            if (this is CheckedTextView) {
                isChecked = selected
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    setCheckMarkTintList(ColorStateList.valueOf(palette.accentSurfaceText))
                }
            }
        }
    }
    setSelection(selectedIndex, false)
    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(
            parent: AdapterView<*>?,
            view: View?,
            position: Int,
            id: Long,
        ) {
            val candidateId = entries.getOrNull(position)?.first
            if (candidateId == activeCandidateId || !selectionEnabled) return
            activeCandidateId = candidateId
            candidateId?.let(onSelected)
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }
}

private fun Spinner.hostCandidateDropdownBackground(
    palette: HostSettingsPalette,
): Drawable {
    val panel = hostSettingsStateBackground(
        context = context,
        normalColor = palette.surfaceElevated,
        focusedColor = palette.accentSurface,
        outlineColor = palette.outline,
        radiusDp = 12,
    )
    val arrow = DrawableCompat.wrap(
        requireNotNull(context.getDrawable(R.drawable.ic_dropdown_arrow)).mutate(),
    ).also {
        DrawableCompat.setTintList(it, ColorStateList.valueOf(palette.secondaryText))
    }
    return HostDropdownBackground(
        panel = panel,
        arrow = arrow,
        arrowSize = context.dp(24),
        arrowEndInset = context.dp(14),
    )
}

internal fun HostWirelessProjectionCandidate.dropdownLabel(): String =
    buildString {
        append(name.ifBlank { detail })
        if (name.isNotBlank() && detail.isNotBlank()) {
            append(" · ")
            append(detail)
        }
    }

const val HOST_CANDIDATE_DROPDOWN_TAG = "host_candidate_dropdown"

internal class HostDropdownBackground(
    private val panel: Drawable,
    private val arrow: Drawable,
    private val arrowSize: Int,
    private val arrowEndInset: Int,
) : Drawable() {
    override fun draw(canvas: Canvas) {
        panel.draw(canvas)
        arrow.draw(canvas)
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        panel.bounds = bounds
        val left = bounds.right - arrowEndInset - arrowSize
        val top = bounds.centerY() - arrowSize / 2
        arrow.setBounds(left, top, left + arrowSize, top + arrowSize)
    }

    override fun isStateful(): Boolean = panel.isStateful || arrow.isStateful

    override fun onStateChange(state: IntArray): Boolean =
        panel.setState(state) or arrow.setState(state)

    override fun setAlpha(alpha: Int) {
        panel.alpha = alpha
        arrow.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        panel.colorFilter = colorFilter
        arrow.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
