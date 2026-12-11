package com.geekplay

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.hostSettingsActionButton

/** Shared smoothness-test panel used by every projection protocol. */
internal class SmoothnessPanel(private val context: Context) {
    data class Action(
        val label: String,
        val primary: Boolean = false,
        val onClick: () -> Unit,
    )

    private var overlay: Pair<HostUiShell, View>? = null
    private var lastContent: Any? = null

    fun show(
        shell: HostUiShell,
        palette: HostSettingsPalette,
        title: String,
        note: String?,
        actions: List<Action>,
    ) {
        val content = listOf(
            shell,
            title,
            note,
            actions.map { it.label to it.primary },
        )
        if (overlay?.first === shell && lastContent == content) return
        hide()
        fun dp(value: Int) =
            (value * context.resources.displayMetrics.density + .5f).toInt()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadius = dp(8).toFloat()
            }
            addView(
                TextView(context).apply {
                    text = title
                    textSize = 16f
                    setTextColor(palette.primaryText)
                },
            )
            note?.takeIf(String::isNotBlank)?.let { value ->
                addView(
                    TextView(context).apply {
                        text = value
                        setTextColor(palette.secondaryText)
                    },
                )
            }
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    actions.forEachIndexed { index, action ->
                        addView(
                            hostSettingsActionButton(
                                context = context,
                                text = action.label,
                                palette = palette,
                                primary = action.primary,
                                onClick = action.onClick,
                            ),
                            LinearLayout.LayoutParams(-2, -2).apply {
                                if (index > 0) marginStart = dp(8)
                            },
                        )
                    }
                },
            )
        }
        shell.root.addView(
            panel,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(12)
                marginStart = dp(8)
                marginEnd = dp(8)
            },
        )
        overlay = shell to panel
        lastContent = content
    }

    fun hide() {
        val (_, view) = overlay ?: return
        overlay = null
        lastContent = null
        (view.parent as? FrameLayout)?.removeView(view)
    }
}
