package com.geekplay.ui.geekplay

import android.content.Context
import android.content.res.Configuration
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoOutput

object GeekPlayHostUi {
    fun createSettingsView(
        context: Context,
        initialState: HostSettingsUiState,
        navigationDestination: String? = null,
        commands: HostCommandCallbacks,
    ): HostSettingsView = GeekPlayHostSettingsView(
        context = context,
        initialState = initialState,
        palette = geekPlayHostPalette(initialState.draft.host.appearance.resolveDark(
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES,
        )),
        commands = commands,
    ).also { it.restoreNavigationDestination(navigationDestination) }

    fun createShell(
        context: Context,
        settingsState: HostSettingsUiState,
        settingsNavigationDestination: String? = null,
        videoOutput: HostVideoOutput = HostVideoOutput.TEXTURE,
        callbacks: HostUiCallbacks,
    ): HostUiShell {
        val palette = geekPlayHostPalette(settingsState.draft.host.appearance.resolveDark(
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES,
        ))
        return GeekPlayHostUiShell(
            context, settingsState.productIdentity,
            createSettingsView(context, settingsState, settingsNavigationDestination, callbacks.commands),
            callbacks, palette, videoOutput,
        )
    }
}

/** Keeps one concrete shell and its navigation across appearance and Activity changes. */
class GeekPlayUiMountController(private val context: Context) : AutoCloseable {
    var current: HostUiShell? = null
        private set

    fun mount(
        settingsState: HostSettingsUiState,
        videoOutput: HostVideoOutput,
        callbacks: HostUiCallbacks,
        settingsNavigationDestination: String? = null,
    ): HostUiShell {
        val next = GeekPlayHostUi.createShell(
            context, settingsState, settingsNavigationDestination, videoOutput, callbacks,
        )
        val previous = current
        current = next
        previous?.close()
        return next
    }

    override fun close() {
        current?.close()
        current = null
    }
}
