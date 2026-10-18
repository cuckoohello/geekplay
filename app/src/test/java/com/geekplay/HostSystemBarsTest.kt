package com.geekplay

import android.view.View
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class HostSystemBarsTest {
    @Test
    fun settingsUseTheInterfaceSpecificFullscreenPolicy() {
        val geekPlay = resolveHostSystemBarsVisibility(
            settingsKeepSystemBarsVisible = true,
            settingsOpen = true,
            configuredHideTopBar = true,
            configuredHideBottomBar = true,
        )
        val xcertPlay = resolveHostSystemBarsVisibility(
            settingsKeepSystemBarsVisible = false,
            settingsOpen = true,
            configuredHideTopBar = false,
            configuredHideBottomBar = false,
        )

        assertFalse(geekPlay.hideTopBar)
        assertFalse(geekPlay.hideBottomBar)
        assertTrue(xcertPlay.hideTopBar)
        assertTrue(xcertPlay.hideBottomBar)
    }

    @Test
    fun projectionUsesTheConfiguredSystemBarsForBothInterfaces() {
        listOf(true, false).forEach { keepVisible ->
            val visibility = resolveHostSystemBarsVisibility(
                settingsKeepSystemBarsVisible = keepVisible,
                settingsOpen = false,
                configuredHideTopBar = true,
                configuredHideBottomBar = false,
            )

            assertTrue(visibility.hideTopBar)
            assertFalse(visibility.hideBottomBar)
        }
    }

    @Test
    fun hiddenBarsUsePreRFullscreenLayoutWithoutInsets() {
        val plan = preRSystemBarsPlan(
            hideTopBar = true,
            hideBottomBar = true,
        )

        assertTrue(plan.addedWindowFlags.has(WindowManager.LayoutParams.FLAG_FULLSCREEN))
        assertTrue(plan.addedWindowFlags.has(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
        assertEquals(0, plan.clearedWindowFlags)
        assertTrue(plan.systemUiVisibility.has(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN))
        assertTrue(plan.systemUiVisibility.has(View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION))
        assertTrue(plan.systemUiVisibility.has(View.SYSTEM_UI_FLAG_FULLSCREEN))
        assertTrue(plan.systemUiVisibility.has(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION))
        assertTrue(plan.systemUiVisibility.has(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY))
    }

    @Test
    fun visibleBarsClearPreRFullscreenLayout() {
        val plan = preRSystemBarsPlan(
            hideTopBar = false,
            hideBottomBar = false,
        )

        assertEquals(0, plan.addedWindowFlags)
        assertTrue(plan.clearedWindowFlags.has(WindowManager.LayoutParams.FLAG_FULLSCREEN))
        assertTrue(plan.clearedWindowFlags.has(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
        assertEquals(View.SYSTEM_UI_FLAG_LAYOUT_STABLE, plan.systemUiVisibility)
    }

    @Test
    fun partiallyHiddenBarsNeverRetainThePreRNoLimitsFallback() {
        val topOnly = preRSystemBarsPlan(
            hideTopBar = true,
            hideBottomBar = false,
        )
        val bottomOnly = preRSystemBarsPlan(
            hideTopBar = false,
            hideBottomBar = true,
        )

        assertTrue(topOnly.addedWindowFlags.has(WindowManager.LayoutParams.FLAG_FULLSCREEN))
        assertTrue(topOnly.clearedWindowFlags.has(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
        assertTrue(topOnly.systemUiVisibility.has(View.SYSTEM_UI_FLAG_FULLSCREEN))
        assertFalse(topOnly.systemUiVisibility.has(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION))

        assertTrue(bottomOnly.clearedWindowFlags.has(WindowManager.LayoutParams.FLAG_FULLSCREEN))
        assertTrue(bottomOnly.clearedWindowFlags.has(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
        assertFalse(bottomOnly.systemUiVisibility.has(View.SYSTEM_UI_FLAG_FULLSCREEN))
        assertTrue(bottomOnly.systemUiVisibility.has(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION))
    }

    private fun Int.has(flag: Int): Boolean = this and flag == flag
}
