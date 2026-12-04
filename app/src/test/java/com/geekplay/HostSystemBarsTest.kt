package com.geekplay

import com.geekplay.ui.host.HostConnectionPhase
import com.geekplay.ui.host.HostConnectionUiState
import com.geekplay.ui.host.HostUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class HostSystemBarsTest {
    @Test
    fun connectionProgressAndNonProjectionPagesKeepBothSystemBars() {
        val connected = HostUiState(
            settingsOpen = false,
            safeAreaEditorOpen = false,
            debugLogsEnabled = false,
            projection = testProjectionSettings(),
            connection = HostConnectionUiState(phase = HostConnectionPhase.CONNECTED),
        )
        listOf(
            connected.copy(connection = HostConnectionUiState(phase = HostConnectionPhase.IDLE)),
            connected.copy(connection = HostConnectionUiState(phase = HostConnectionPhase.CONNECTING)),
            connected.copy(connection = HostConnectionUiState(phase = HostConnectionPhase.STOPPING)),
            connected.copy(connectionStatusOpen = true),
            connected.copy(settingsOpen = true),
            connected.copy(safeAreaEditorOpen = true),
        ).forEach { page ->
            assertEquals(HostSystemBarsVisibility(false, false), resolveHostSystemBarsVisibility(
                projectionVisible = page.showsProjection, configuredHideTopBar = true, configuredHideBottomBar = true,
            ))
        }
    }

    @Test
    fun projectingUsesTheConfiguredSystemBars() {
        for (top in listOf(false, true)) for (bottom in listOf(false, true)) {
            assertEquals(HostSystemBarsVisibility(top, bottom), resolveHostSystemBarsVisibility(
                projectionVisible = true, configuredHideTopBar = top, configuredHideBottomBar = bottom,
            ))
        }
    }
}
