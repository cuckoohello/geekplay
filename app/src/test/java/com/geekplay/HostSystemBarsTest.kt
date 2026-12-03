package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Test

class HostSystemBarsTest {
    @Test
    fun settingsAlwaysShowSystemBarsRegardlessOfProjectionPreferencesOrSession() {
        for (top in listOf(false, true)) for (bottom in listOf(false, true)) {
            for (active in listOf(false, true)) {
                assertEquals(HostSystemBarsVisibility(false, false), resolveHostSystemBarsVisibility(
                    settingsOpen = true, configuredHideTopBar = top, configuredHideBottomBar = bottom,
                    connectionActive = active,
                ))
            }
        }
    }

    @Test
    fun projectingUsesTheConfiguredSystemBars() {
        for (top in listOf(false, true)) for (bottom in listOf(false, true)) {
            assertEquals(HostSystemBarsVisibility(top, bottom), resolveHostSystemBarsVisibility(
                settingsOpen = false, configuredHideTopBar = top, configuredHideBottomBar = bottom,
                connectionActive = true,
            ))
        }
    }

    @Test
    fun theIdleConnectionHomeIsNotFullScreen() {
        assertEquals(HostSystemBarsVisibility(false, false), resolveHostSystemBarsVisibility(
            settingsOpen = false, configuredHideTopBar = true, configuredHideBottomBar = true,
            connectionActive = false,
        ))
    }

    @Test
    fun leavingSettingsRestoresTheProjectionPreference() {
        assertEquals(HostSystemBarsVisibility(false, false), resolveHostSystemBarsVisibility(
            settingsOpen = true, configuredHideTopBar = true, configuredHideBottomBar = true,
            connectionActive = true,
        ))
        assertEquals(HostSystemBarsVisibility(true, true), resolveHostSystemBarsVisibility(
            settingsOpen = false, configuredHideTopBar = true, configuredHideBottomBar = true,
            connectionActive = true,
        ))
    }

}
