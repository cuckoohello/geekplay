package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Test

class HostSystemBarsTest {
    @Test
    fun settingsUseTheConfiguredBarsEvenWithoutAnActiveConnection() {
        for (top in listOf(false, true)) for (bottom in listOf(false, true)) {
            for (active in listOf(false, true)) {
                assertEquals(HostSystemBarsVisibility(top, bottom), resolveHostSystemBarsVisibility(
                    settingsOpen = true, configuredHideTopBar = top, configuredHideBottomBar = bottom,
                    connectionActive = active,
                ))
            }
        }
    }

    @Test
    fun projectingUsesTheConfiguredSystemBars() {
        assertEquals(HostSystemBarsVisibility(true, false), resolveHostSystemBarsVisibility(
            settingsOpen = false, configuredHideTopBar = true, configuredHideBottomBar = false,
        ))
    }

    @Test
    fun theIdleConnectionHomeIsNotFullScreen() {
        assertEquals(HostSystemBarsVisibility(false, false), resolveHostSystemBarsVisibility(
            settingsOpen = false, configuredHideTopBar = true, configuredHideBottomBar = true,
            connectionActive = false,
        ))
    }

}
