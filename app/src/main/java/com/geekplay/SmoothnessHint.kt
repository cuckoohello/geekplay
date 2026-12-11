package com.geekplay

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.R as HostR

internal class SmoothnessHint(
    context: Context,
    private val handler: Handler,
    private val preferenceKey: String,
    private val firstFrameTextRes: Int,
) {
    private val preferences = context.applicationContext
        .getSharedPreferences("smoothness-ui-runtime", Context.MODE_PRIVATE)
    private var overlay: Pair<HostUiShell, View>? = null
    private val hideAfterDelay = Runnable { hide() }

    fun show(shell: HostUiShell, palette: HostSettingsPalette, onOptimize: () -> Unit) {
        if (preferences.getBoolean(preferenceKey, false)) return
        val context = shell.root.context
        fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
        val panel = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            background = GradientDrawable().apply {
                setColor(palette.surfaceElevated)
                cornerRadius = dp(8).toFloat()
            }
            elevation = dp(4).toFloat()
            addView(TextView(context).apply {
                setText(firstFrameTextRes)
                setTextColor(palette.primaryText)
                textSize = 16f
                maxLines = 2
            }, LinearLayout.LayoutParams(-2, -2, 1f))
            addView(TextView(context).apply {
                setText(HostR.string.host_optimize_video_smoothness)
                setTextColor(palette.accent)
                textSize = 16f
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(12), 0, dp(8), 0)
                isFocusable = true
                setOnClickListener { hide(); onOptimize() }
            }, LinearLayout.LayoutParams(-2, -2))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_smoothness_dismiss)
                imageTintList = ColorStateList.valueOf(palette.secondaryText)
                background = null
                scaleType = android.widget.ImageView.ScaleType.CENTER
                contentDescription = context.getString(R.string.carplay_dismiss_smoothness_hint)
                setOnClickListener { hide() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        shell.addContentOverlay(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply {
            marginStart = dp(12)
            marginEnd = dp(12)
        })
        overlay = shell to panel
        preferences.edit().putBoolean(preferenceKey, true).apply()
        handler.postDelayed(hideAfterDelay, DISPLAY_MILLIS)
    }

    fun hide() {
        handler.removeCallbacks(hideAfterDelay)
        val (shell, view) = overlay ?: return
        overlay = null
        shell.removeContentOverlay(view)
    }

    private companion object {
        const val DISPLAY_MILLIS = 5_000L
    }
}
