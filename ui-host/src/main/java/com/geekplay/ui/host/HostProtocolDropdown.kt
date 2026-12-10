package com.geekplay.ui.host

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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
import com.geekplay.projection.ProtocolId

fun hostProtocolDropdown(
    context: Context,
    palette: HostSettingsPalette,
): Spinner = Spinner(context).apply {
    tag = HOST_PROTOCOL_DROPDOWN_TAG
    contentDescription = context.getString(R.string.host_ui_choose_projection_protocol)
    isFocusable = true
    applyHostDropdownPopup(context, palette)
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
    background = HostDropdownBackground(
        panel = panel,
        arrow = arrow,
        arrowSize = context.dp(24),
        arrowEndInset = context.dp(14),
    )
}

fun Spinner.bindHostProtocolDropdown(
    palette: HostSettingsPalette,
    choices: List<HostProtocolChoice>,
    selectedProtocol: ProtocolId,
    selectionEnabled: Boolean,
    onSelected: (ProtocolId) -> Unit,
) {
    require(choices.isNotEmpty())
    require(choices.map(HostProtocolChoice::protocol).distinct().size == choices.size)
    val selectedIndex = choices.indexOfFirst { it.protocol == selectedProtocol }
        .takeIf { it >= 0 }
        ?: 0
    var activeProtocol = choices[selectedIndex].protocol
    onItemSelectedListener = null
    isEnabled = selectionEnabled && choices.size > 1
    alpha = if (isEnabled) 1f else 0.72f
    adapter = object : ArrayAdapter<String>(
        context,
        android.R.layout.simple_spinner_dropdown_item,
        choices.map(HostProtocolChoice::displayName),
    ) {
        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean =
            choices.getOrNull(position)?.selectable == true

        override fun getView(
            position: Int,
            convertView: View?,
            parent: ViewGroup,
        ): View = style(
            view = super.getView(position, convertView, parent),
            position = position,
            selectedView = true,
        )

        override fun getDropDownView(
            position: Int,
            convertView: View?,
            parent: ViewGroup,
        ): View = style(
            view = super.getDropDownView(position, convertView, parent),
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
                textSize = 15f
                typeface = Typeface.create(
                    "sans-serif",
                    if (selected) Typeface.BOLD else Typeface.NORMAL,
                )
                setPadding(
                    context.dp(16),
                    0,
                    context.dp(if (selectedView) 52 else 16),
                    0,
                )
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
            }
            if (!selectedView) {
                minimumHeight = context.dp(48)
                layoutParams = AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(48),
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
            alpha = if (isEnabled(position)) 1f else 0.45f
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
            val choice = choices.getOrNull(position) ?: return
            if (!choice.selectable) return
            val protocol = choice.protocol
            if (protocol == activeProtocol || !selectionEnabled) return
            activeProtocol = protocol
            onSelected(protocol)
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }
}

const val HOST_PROTOCOL_DROPDOWN_TAG = "host_protocol_dropdown"

internal const val HOST_DIRECT_PROTOCOL_CHOICE_LIMIT = 3

fun usesProtocolDropdown(choiceCount: Int): Boolean =
    choiceCount > HOST_DIRECT_PROTOCOL_CHOICE_LIMIT
