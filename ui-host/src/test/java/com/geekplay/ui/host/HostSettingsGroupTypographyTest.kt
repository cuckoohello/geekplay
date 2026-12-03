package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId
import com.geekplay.ui.geekplay.GeekPlayHostUi
import com.geekplay.ui.geekplay.geekPlayHostPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 26])
class HostSettingsGroupTypographyTest {
    @Test
    fun englishGroupTitlesUseTheSameTypefaceInBothInitialStates() {
        val context = RuntimeEnvironment.getApplication()
        val palette = geekPlayHostPalette(dark = true)
        val metrics = HostSettingsMetrics.of(1328f, 720f, 160)
        for (title in listOf("CarPlay", "CarLife", "HUD", "CarPlay \u8bbe\u7f6e")) {
            val rows = listOf(false, true).map { selected ->
                hostSettingsGroupRow(context, title, null, palette, metrics, selected, 100) {}
            }
            val labels = rows.map { it.getChildAt(0) as TextView }
            assertEquals(labels[0].typeface, labels[1].typeface)
            assertEquals(labels[0].paint.measureText(title), labels[1].paint.measureText(title), 0f)
            assertFalse(rows[0].isSelected)
            assertTrue(rows[1].isSelected)
            assertEquals(palette.primaryText, labels[0].currentTextColor)
            assertEquals(palette.accentSurfaceText, labels[1].currentTextColor)
        }
    }

    @Test
    fun selectingEnglishGroupsKeepsTheirTypefaceTextWidthAndBounds() {
        for (density in listOf(160, 240)) {
            val context = sizedContext(density)
            val settings = GeekPlayHostUi.createSettingsView(
                context = context,
                initialState = HostSettingsUiState(
                    productIdentity = ProductIdentity("Test Product", "test-product"),
                    draft = testProductSettings(host = testHostSettings()),
                    availableHotspotModes = listOf(WirelessHotspotMode.WIFI_P2P),
                    hotspotSummary = "Stopped",
                    manualHotspotError = null,
                    appVersionName = "test",
                    canExitApplication = true,
                    connection = HostConnectionUiState(capabilities = listOf(
                        testHostConnectionCapability(ProtocolId("carplay"), ConnectionMethodKind.WIRELESS, true, protocolDisplayName = "CarPlay"),
                        testHostConnectionCapability(ProtocolId("carlife"), ConnectionMethodKind.USB, true, protocolDisplayName = "CarLife"),
                    )),
                ),
                commands = HostCommandCallbacks({}, {}, {}, {}, {}),
            )
            try {
                settings.view.layoutAt(1920, 720)
                val rows = listOf("protocol-carplay", "protocol-carlife").map {
                    requireNotNull(settings.view.findViewWithTag<LinearLayout>(it))
                }
                val labels = rows.map { it.getChildAt(0) as TextView }
                val fonts = labels.map { it.typeface }
                val widths = labels.map { it.paint.measureText(it.text.toString()) }
                val bounds = labels.map { listOf(it.left, it.top, it.right, it.bottom) }
                assertEquals(Typeface.create("sans-serif", Typeface.NORMAL), fonts[0])
                assertEquals(fonts[0], fonts[1])
                repeat(3) {
                    for (target in rows) {
                        target.performClick()
                        settings.view.layoutAt(1920, 720)
                        assertTrue(target.isSelected)
                        labels.forEachIndexed { index, label ->
                            assertEquals(fonts[index], label.typeface)
                            assertEquals(widths[index], label.paint.measureText(label.text.toString()), 0f)
                            assertEquals(bounds[index], listOf(label.left, label.top, label.right, label.bottom))
                        }
                    }
                }
            } finally {
                settings.close()
            }
        }
    }

    private fun sizedContext(density: Int): Context {
        val context = RuntimeEnvironment.getApplication()
        val configuration = Configuration(context.resources.configuration).apply {
            densityDpi = density
            screenWidthDp = 1920 * 160 / density
            screenHeightDp = 720 * 160 / density
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        return context.createConfigurationContext(configuration).also {
            it.resources.displayMetrics.widthPixels = 1920
            it.resources.displayMetrics.heightPixels = 720
        }
    }

    private fun View.layoutAt(width: Int, height: Int) {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }
}
