package com.geekplay.ui.host

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

fun showHostDiagnosticReport(
    context: Context,
    palette: HostSettingsPalette,
    log: String?,
    shortened: Boolean,
    onBack: () -> Unit,
    onSubmit: (description: String, email: String?, completion: (String?) -> Unit) -> Unit,
): Dialog {
    lateinit var dialog: Dialog
    val controls = HostSettingsControls(context, palette)
    val strings = context.resources
    fun row(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(top) }
    fun field(label: Int, hint: Int, type: Int, limit: Int) = EditText(context).apply {
        id = View.generateViewId()
        contentDescription = strings.getString(label)
        setHint(hint)
        inputType = type
        textSize = 16f
        setTextColor(palette.primaryText)
        setHintTextColor(palette.secondaryText)
        background = hostRoundedBackground(context, palette.surfaceElevated, 8, palette.outline)
        setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        minimumHeight = context.dp(48)
        filters = arrayOf(InputFilter.LengthFilter(limit))
    }
    fun action(label: Int, primary: Boolean = false, click: () -> Unit) =
        hostSettingsActionButton(context, strings.getString(label), palette, primary, onClick = click)

    val footer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    dialog = showHostCheckDialog(context, palette, strings.getString(R.string.host_report_title), footer) {
        val content = this
        isFocusableInTouchMode = true
        val description = field(R.string.host_report_description, R.string.host_report_description_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 1_000).apply {
            setMinLines(3)
            setMaxLines(5)
            gravity = Gravity.TOP or Gravity.START
        }
        val email = field(R.string.host_report_email, R.string.host_report_email_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 254).apply { setSingleLine(true) }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            description.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            email.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        fun label(resource: Int, field: EditText) = controls.text(strings.getString(resource), 16f, palette.primaryText).apply {
            labelFor = field.id
        }
        addView(label(R.string.host_report_description, description), row())
        addView(description, row(top = 4))
        addView(label(R.string.host_report_email, email), row(top = 12))
        addView(email, row(top = 4))

        val logPreview = log?.let { text ->
            ScrollView(context).apply {
                visibility = View.GONE
                isNestedScrollingEnabled = true
                addView(controls.text(text, 13f, palette.primaryText).apply {
                    typeface = Typeface.MONOSPACE
                    val pad = context.dp(10)
                    setPadding(pad, pad, pad, pad)
                    setBackgroundColor(palette.surfaceElevated)
                })
            }
        }
        addView(hostSettingsDivider(context, palette.outline), LinearLayout.LayoutParams(-1, context.dp(1)).apply {
            topMargin = context.dp(12)
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(controls.text(strings.getString(R.string.host_report_log), 16f, palette.primaryText))
                val note = when {
                    log == null -> R.string.host_report_log_unavailable
                    shortened -> R.string.host_report_log_shortened
                    else -> R.string.host_report_log_latest
                }
                addView(controls.text(strings.getString(note), 14f, palette.secondaryText))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (logPreview != null) {
                val toggle = action(R.string.host_settings_view) {}
                toggle.setOnClickListener {
                    val show = logPreview.visibility != View.VISIBLE
                    logPreview.visibility = if (show) View.VISIBLE else View.GONE
                    toggle.setText(if (show) R.string.host_report_collapse_log else R.string.host_settings_view)
                }
                addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
            }
        }, row(top = 6))
        if (logPreview != null) addView(logPreview, row(top = 6).apply { height = context.dp(132) })

        val error = controls.text(
            strings.getString(R.string.host_report_failed, strings.getString(R.string.host_feedback_email)),
            14f,
            palette.danger,
        ).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        footer.addView(error, row(top = 6))
        var sending = false
        val back = action(R.string.host_settings_return_previous) { dialog.dismiss(); onBack() }
        val submit = action(R.string.host_report_submit, primary = true) {}
        fun syncSubmit() { submit.isEnabled = !sending && description.text.isNotBlank() }
        description.onReportTextChanged { syncSubmit() }
        email.onReportTextChanged { email.error = null }
        submit.setOnClickListener {
            if (sending) return@setOnClickListener
            val message = description.text.toString().trim().takeIf(String::isNotEmpty) ?: return@setOnClickListener
            val contact = email.text.toString().trim().takeIf(String::isNotEmpty)
            if (contact != null && !REPORT_EMAIL.matches(contact)) {
                email.error = strings.getString(R.string.host_report_email_invalid)
                email.requestFocus()
                return@setOnClickListener
            }
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(description.windowToken, 0)
            sending = true
            description.isEnabled = false
            email.isEnabled = false
            back.isEnabled = false
            dialog.setCancelable(false)
            error.visibility = View.GONE
            submit.setText(R.string.host_report_sending)
            syncSubmit()
            onSubmit(message, contact) completion@{ receipt ->
                if (!dialog.isShowing) return@completion
                dialog.setCancelable(true)
                if (receipt == null) {
                    sending = false
                    description.isEnabled = true
                    email.isEnabled = true
                    back.isEnabled = true
                    submit.setText(R.string.host_report_submit)
                    error.visibility = View.VISIBLE
                    syncSubmit()
                } else {
                    content.removeAllViews()
                    content.addView(hostSettingsTitle(context, strings.getString(R.string.host_report_sent), palette.primaryText, 24f))
                    content.addView(controls.text(strings.getString(R.string.host_report_number, receipt), 18f, palette.primaryText).apply {
                        setTextIsSelectable(true)
                    }, row(top = 12))
                    footer.removeAllViews()
                    val done = action(R.string.host_settings_done, primary = true) { dialog.dismiss(); onBack() }
                    footer.addView(hostMeasuredActions(context, listOf(done)), row(top = 8))
                    content.announceForAccessibility(strings.getString(R.string.host_report_sent))
                }
            }
        }
        footer.addView(hostMeasuredActions(context, listOf(back, submit)), row(top = 8))
        requestFocus()
        syncSubmit()
    }
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    return dialog
}

private val REPORT_EMAIL = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")

private fun EditText.onReportTextChanged(action: () -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(text: Editable?) = action()
})
