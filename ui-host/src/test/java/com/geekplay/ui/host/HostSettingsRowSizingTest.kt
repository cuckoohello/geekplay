package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.geekplay.ui.geekplay.geekPlayHostPalette
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostSettingsRowSizingTest {
    @Test fun readOnlyValuesUseAvailableSpaceInsteadOfTheOldFixedControlSlot() {
        val context = context()
        val controls = controls(context)
        val value = "蓝牙控制已连接，投屏网络准备完成，可开始无线投屏"
        val row = controls.status("连接状态", value) as LinearLayout
        row.layoutAt(1326)
        val text = row.getChildAt(1) as TextView
        assertEquals(LinearLayout.HORIZONTAL, row.orientation)
        assertEquals(1, text.lineCount)
        assertTrue(text.width > context.dp(330))
        assertEquals(controls.metrics.titleSizeSp * context.resources.displayMetrics.scaledDensity, text.textSize, .01f)
        assertEquals(row.width, text.right)
    }

    @Test fun compoundRowsKeepValuesReadableAndButtonsRightAlignedAcrossValueChanges() {
        for (locale in listOf(Locale.SIMPLIFIED_CHINESE, Locale.US)) {
            val context = context(locale)
            val controls = controls(context)
            val value = controls.text(context.getString(R.string.host_audio_channel_system_default), controls.metrics.noteSizeSp, controls.palette.secondaryText)
            val button = controls.action(context.getString(R.string.host_audio_channel_choose)) {}
            val row = controls.valueActionRow("语音助手", value, button)
            row.layoutAt(1326)
            assertEquals(LinearLayout.HORIZONTAL, (button.parent as LinearLayout).orientation)
            assertEquals(1, value.lineCount)
            assertEquals(1326, button.rightIn(row))
            val buttonWidth = button.width
            value.text = context.getString(R.string.host_audio_channel_value, 19)
            row.layoutAt(1326)
            assertEquals(1, value.lineCount)
            assertEquals(1326, button.rightIn(row))
            assertEquals(buttonWidth, button.width)
        }
    }

    @Test fun longValuesWrapOnlyWhenTheAvailableWidthReallyRunsOut() {
        val context = context()
        val controls = controls(context)
        val value = "这是需要完整保留的连接失败说明，请检查手机与车机的连接状态后再操作"
        val row = controls.status("连接状态", value) as LinearLayout
        row.layoutAt(320)
        val text = row.getChildAt(1) as TextView
        assertEquals(LinearLayout.VERTICAL, row.orientation)
        assertTrue(text.lineCount > 1)
        assertEquals(value.length, text.layout.getLineEnd(text.lineCount - 1))
        assertNull(text.ellipsize)
        assertTrue(text.bottom <= row.height)
        assertEquals(controls.metrics.titleSizeSp * context.resources.displayMetrics.scaledDensity, text.textSize, .01f)
    }

    @Test fun aNarrowCompoundRowStacksWithoutClippingEitherTheValueOrAction() {
        val context = context()
        val controls = controls(context)
        val value = controls.text("系统默认", controls.metrics.noteSizeSp, controls.palette.secondaryText)
        val button = controls.action("选择") {}
        val row = controls.valueActionRow("语音助手", value, button)
        row.layoutAt(320)
        assertEquals(LinearLayout.VERTICAL, row.orientation)
        assertEquals(1, value.lineCount)
        assertEquals(320, button.rightIn(row))
        assertTrue(button.bottom <= (button.parent as View).height)
    }

    @Test fun controlsKeepStableWidthsAndSegmentedLabelsDoNotNeedToWrapInWideRows() {
        for ((locale, labels) in listOf(
            Locale.SIMPLIFIED_CHINESE to listOf("投屏音频", "原车蓝牙"),
            Locale.US to listOf("Projection audio", "Vehicle Bluetooth"),
        )) {
            val context = context(locale)
            val controls = controls(context)
            var selected = 0
            val row = controls.segmented("声音播放方式", labels.mapIndexed { i, label -> i to label }, 0) { selected = it }
                as LinearLayout
            row.layoutAt(1326)
            val group = row.getChildAt(1) as LinearLayout
            val buttons = (0 until group.childCount).map { group.getChildAt(it) as Button }
            buttons.forEach { assertEquals(1, it.lineCount) }
            val width = group.width
            buttons[1].performClick()
            row.layoutAt(1326)
            assertEquals(1, selected)
            assertEquals(width, group.width)
            assertEquals(1, buttons[1].lineCount)
        }
    }

    @Test fun inputsAndDropdownsDoNotMoveWhenTheirValuesChange() {
        val context = context()
        val controls = controls(context)
        val input = controls.input("热点名称", "GeekPlay") {} as LinearLayout
        input.layoutAt(1326)
        val editor = input.getChildAt(1) as EditText
        val inputWidth = editor.width
        editor.setText("GeekPlay".repeat(30))
        input.layoutAt(1326)
        assertEquals(inputWidth, editor.width)
        val dropdown = controls.dropdown("显示设置", listOf(0 to "默认", 1 to "保持完整画面并使用车机实际分辨率"), 0) {} as LinearLayout
        dropdown.layoutAt(1326)
        val spinner = dropdown.getChildAt(1) as Spinner
        val dropdownWidth = spinner.width
        spinner.setSelection(1)
        dropdown.layoutAt(1326)
        assertEquals(dropdownWidth, spinner.width)
        assertTrue(dropdownWidth > context.dp(330))
    }

    @Test fun aDynamicStatusUpdatesWithoutReplacingItsRowOrClippingTheValue() {
        val context = context()
        val controls = controls(context)
        val row = controls.status("连接状态", "等待连接") as LinearLayout
        row.layoutAt(1326)
        val text = row.getChildAt(1) as TextView
        text.text = "蓝牙控制已连接，投屏网络准备完成，可开始无线投屏"
        row.layoutAt(1326)
        assertTrue(text === row.getChildAt(1))
        assertEquals(1, text.lineCount)
        assertTrue(text.width > context.dp(330))
    }

    private fun context(locale: Locale = Locale.SIMPLIFIED_CHINESE): Context {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply {
            setLocale(locale)
            densityDpi = DisplayMetrics.DENSITY_DEFAULT
            screenWidthDp = 1920
            screenHeightDp = 720
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        return app.createConfigurationContext(config)
    }

    private fun controls(context: Context) = HostSettingsControls(
        context, geekPlayHostPalette(dark = true),
        metricsProvider = { context.hostLayoutSpec(1920, 720).detailPane().settingsMetrics },
    )

    private fun View.layoutAt(width: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.rightIn(root: ViewGroup): Int {
        val bounds = Rect()
        getDrawingRect(bounds)
        root.offsetDescendantRectToMyCoords(this, bounds)
        return bounds.right
    }
}
