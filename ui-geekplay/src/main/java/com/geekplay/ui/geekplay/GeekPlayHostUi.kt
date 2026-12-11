package com.geekplay.ui.geekplay

import android.content.Context
import com.geekplay.configuration.HostAppearance
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostHomeStyle
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostUiState

object GeekPlayHostUi {
    fun createSettingsView(
        context: Context,
        initialState: HostSettingsUiState,
        navigationDestination: String? = null,
        commands: HostCommandCallbacks,
    ): HostSettingsView = GeekPlayHostSettingsView(
        context = context,
        initialState = initialState,
        palette = geekPlayHostPalette(context, initialState.draft.host.appearance),
        commands = commands,
    ).also { it.restoreNavigationDestination(navigationDestination) }

    fun createShell(
        context: Context,
        settingsState: HostSettingsUiState,
        settingsNavigationDestination: String? = null,
        videoOutput: HostVideoOutput = HostVideoOutput.TEXTURE,
        callbacks: HostUiCallbacks,
        homeStyle: HostHomeStyle = HostHomeStyle.HANDHELD,
    ): HostUiShell {
        val palette = geekPlayHostPalette(context, settingsState.draft.host.appearance)
        return GeekPlayHostUiShell(
            context, settingsState.productIdentity,
            createSettingsView(context, settingsState, settingsNavigationDestination, callbacks.commands),
            callbacks, palette, videoOutput, homeStyle,
        )
    }
}

/** Keeps one concrete shell and its navigation across appearance and Activity changes. */
class GeekPlayUiMountController(private val context: Context, private val homeStyle: HostHomeStyle = HostHomeStyle.HANDHELD) : AutoCloseable {
    var current: HostUiShell? = null
        private set

    fun mount(
        settingsState: HostSettingsUiState,
        videoOutput: HostVideoOutput,
        callbacks: HostUiCallbacks,
        settingsNavigationDestination: String? = null,
    ): HostUiShell {
        val next = GeekPlayHostUi.createShell(
            context, settingsState, settingsNavigationDestination, videoOutput, callbacks, homeStyle,
        )
        val previous = current
        next.debugLogsCollapsed = previous?.debugLogsCollapsed ?: false
        current = next
        previous?.close()
        return next
    }

    fun render(state: HostUiState, appearance: HostAppearance) {
        current?.let { shell ->
            shell.setPalette(geekPlayHostPalette(context, appearance))
            shell.render(state)
        }
    }

    override fun close() {
        current?.close()
        current = null
    }
}
