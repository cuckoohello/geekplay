package com.geekplay

import android.app.Activity
import android.content.pm.PackageManager
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.geekplay.protocol.carplay.ui.CarPlayImageCropActivity
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28, 30], application = android.app.Application::class)
@Suppress("DEPRECATION")
class HostSystemBarsWindowTest {
    @Test
    fun legacyNavigationBarOutsideTheDecorDoesNotChangeTheProjectionTarget() {
        val display = DisplaySize(1_920, 720)
        val available = DisplaySize(1_920, 640)
        val connection = DisplaySize(1_920, 590)
        val insets = WindowInsetsCompat.Builder().setStableInsets(Insets.of(0, 50, 0, 0)).build()
        listOf(
            HostSystemBarsVisibility(true, true) to display,
            HostSystemBarsVisibility(true, false) to available,
            HostSystemBarsVisibility(false, true) to DisplaySize(1_920, 670),
            HostSystemBarsVisibility(false, false) to connection,
        ).forEach { (bars, target) ->
            assertEquals(target, resolveLegacyProjectionDisplaySize(display, available, connection, insets, bars))
            assertEquals(target, resolveLegacyProjectionDisplaySize(display, available, target, insets, bars))
        }
    }

    @Test
    @Config(sdk = [30, 35])
    fun projectionTargetUsesTheSameWindowAndStableInsetsRegardlessOfThePage() {
        val fullWindow = DisplaySize(1_920, 720)
        val statusBar = WindowInsetsCompat.Type.statusBars()
        val navBar = WindowInsetsCompat.Type.navigationBars()
        val insets = WindowInsetsCompat.Builder()
            .setInsetsIgnoringVisibility(statusBar, Insets.of(0, 50, 0, 0))
            .setInsetsIgnoringVisibility(navBar, Insets.of(0, 0, 0, 80))
        val visible = insets.setVisible(statusBar or navBar, true).build()
        val hidden = insets.setVisible(statusBar or navBar, false).build()
        val connectionPage = DisplaySize(1_920, 590)
        listOf(
            HostSystemBarsVisibility(true, true) to fullWindow,
            HostSystemBarsVisibility(true, false) to DisplaySize(1_920, 640),
            HostSystemBarsVisibility(false, true) to DisplaySize(1_920, 670),
            HostSystemBarsVisibility(false, false) to connectionPage,
        ).forEach { (bars, expected) ->
            assertEquals(expected, resolveProjectionDisplaySize(fullWindow, connectionPage, visible, bars))
            assertEquals(expected, resolveProjectionDisplaySize(fullWindow, expected, hidden, bars))
        }
    }

    @Test
    @Config(sdk = [23, 28, 30, 35])
    fun allManifestActivityThemesLeaveSystemBarBackgroundsToTheSystem() {
        val application = RuntimeEnvironment.getApplication()
        val activities = requireNotNull(application.packageManager.getPackageInfo(
            application.packageName,
            PackageManager.GET_ACTIVITIES,
        ).activities)
        assertTrue(activities.any { it.name == CarPlayImageCropActivity::class.java.name })
        for (activity in activities) {
            val context = ContextThemeWrapper(application, activity.themeResource)
            val attributes = context.obtainStyledAttributes(
                intArrayOf(android.R.attr.windowDrawsSystemBarBackgrounds),
            )
            try {
                assertEquals(activity.name, false, attributes.getBoolean(0, true))
            } finally {
                attributes.recycle()
            }
        }
    }

    @Test
    fun hostWindowVisibilityChangesDoNotTakeSystemBarBackgroundOwnership() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        controller.get().setTheme(R.style.Theme_GeekPlay)
        val activity = controller.setup().get()
        activity.setContentView(View(activity))
        val modes = listOf(false to false, true to false, false to true, true to true)
        for ((top, bottom) in modes + modes.reversed()) {
            HostSystemBars.apply(activity.window, top, bottom)
            assertEquals(
                0,
                activity.window.attributes.flags and
                    WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            )
        }
        activity.finish()
    }

    @Test
    @Config(sdk = [35])
    fun enforcedEdgeToEdgeKeepsContentOutsideRequestedVisibleBarsWithoutAccumulatingInsets() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val child = FrameLayout(activity)
        activity.setContentView(child)
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        val insets = windowInsets()
        val modes = listOf(false to false, true to false, false to true, true to true)
        for ((top, bottom) in modes + modes.reversed()) {
            HostSystemBars.apply(activity.window, top, bottom)
            repeat(2) {
                ViewCompat.dispatchApplyWindowInsets(content, insets)
                content.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                content.layout(0, 0, 1080, 720)
                assertEquals(if (top) 0 else 24, child.top)
                assertEquals(if (bottom) 720 else 672, child.bottom)
                assertEquals(1080, child.width)
            }
        }
        activity.finish()
    }

    @Test
    @Config(sdk = [35])
    fun enforcedEdgeToEdgeHandlesSideNavigationCutoutsAndKeyboardWithoutAddingTheirInsetsTogether() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(View(activity))
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        val insets = windowInsets(navigation = Insets.of(0, 0, 80, 0),
            cutout = Insets.of(16, 32, 0, 0), keyboard = Insets.of(0, 0, 0, 200))
        HostSystemBars.apply(activity.window, false, false)
        ViewCompat.dispatchApplyWindowInsets(content, insets)
        assertEquals(16, content.paddingLeft)
        assertEquals(32, content.paddingTop)
        assertEquals(80, content.paddingRight)
        assertEquals(200, content.paddingBottom)

        HostSystemBars.apply(activity.window, true, true)
        ViewCompat.dispatchApplyWindowInsets(content, insets)
        assertEquals(16, content.paddingLeft)
        assertEquals(32, content.paddingTop)
        assertEquals(0, content.paddingRight)
        assertEquals(200, content.paddingBottom)
        ViewCompat.dispatchApplyWindowInsets(content, windowInsets())
        assertEquals(0, content.paddingLeft)
        assertEquals(0, content.paddingTop)
        assertEquals(0, content.paddingRight)
        assertEquals(0, content.paddingBottom)
        activity.finish()
    }

    @Test
    @Config(sdk = [23, 28, 30])
    fun olderWindowsDoNotGetASecondContentInsetOwner() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(View(activity))
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        HostSystemBars.apply(activity.window, false, false)
        ViewCompat.dispatchApplyWindowInsets(content, windowInsets())
        assertEquals(0, content.paddingTop)
        assertEquals(0, content.paddingBottom)
        activity.finish()
    }

    @Test
    @Config(sdk = [23, 28])
    fun allVisibilityModesUseTheCompatControllerWithoutNoLimitsOrPartialEdgeToEdge() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val window = activity.window
        val modes = listOf(false to false, true to false, false to true, true to true)
        val layoutFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        for ((top, bottom) in modes + modes.reversed()) {
            HostSystemBars.apply(window, top, bottom)
            val flags = window.decorView.systemUiVisibility
            assertEquals(top, flags and View.SYSTEM_UI_FLAG_FULLSCREEN != 0)
            assertEquals(bottom, flags and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION != 0)
            assertEquals(if (top && bottom) layoutFlags else 0, flags and layoutFlags)
            assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        }
        activity.finish()
    }

    @Test
    fun visibilityUpdatesPreserveOriginalColorsAndSystemBarAppearanceFlags() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val window = activity.window
        window.statusBarColor = 0xff123456.toInt()
        window.navigationBarColor = 0xff654321.toInt()
        val appearanceFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or View.SYSTEM_UI_FLAG_LOW_PROFILE
        window.decorView.systemUiVisibility = appearanceFlags
        for ((top, bottom) in listOf(false to false, true to true, true to false, false to false)) {
            HostSystemBars.apply(window, top, bottom)
            assertEquals(0xff123456.toInt(), window.statusBarColor)
            assertEquals(0xff654321.toInt(), window.navigationBarColor)
            assertEquals(appearanceFlags, window.decorView.systemUiVisibility and appearanceFlags)
        }
        activity.finish()
    }

    private fun windowInsets(
        navigation: Insets = Insets.of(0, 0, 0, 48),
        cutout: Insets = Insets.NONE,
        keyboard: Insets = Insets.NONE,
    ): WindowInsetsCompat = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
        .setVisible(WindowInsetsCompat.Type.statusBars(), true)
        .setInsets(WindowInsetsCompat.Type.navigationBars(), navigation)
        .setVisible(WindowInsetsCompat.Type.navigationBars(), true)
        .setInsets(WindowInsetsCompat.Type.displayCutout(), cutout)
        .setInsets(WindowInsetsCompat.Type.ime(), keyboard)
        .setVisible(WindowInsetsCompat.Type.ime(), keyboard != Insets.NONE)
        .build()
}
