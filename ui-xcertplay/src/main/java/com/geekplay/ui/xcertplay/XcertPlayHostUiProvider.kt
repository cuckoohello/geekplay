package com.geekplay.ui.xcertplay

import android.content.Context
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductIdentity
import com.geekplay.ui.host.HostCommandCallbacks
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsUiState
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiCatalog
import com.geekplay.ui.host.HostUiProvider
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoOutput

/** XcertPlay theme/layout pack; protocol and persistence semantics remain outside this module. */
object XcertPlayHostUiProvider : HostUiProvider {
    override val id = HostUiId("xcertplay")
    override val displayName = "XcertPlay"
    override val settingsAccessibilityLabel = "XcertPlay layout"
    override val settingsKeepSystemBarsVisible = false

    override fun palette(dark: Boolean): HostSettingsPalette = xcertPlayHostPalette()

    override fun createSettingsView(
        catalog: HostUiCatalog,
        context: Context,
        initialState: HostSettingsUiState,
        navigationDestination: String?,
        commands: HostCommandCallbacks,
    ): HostSettingsView =
        XcertPlayHostSettingsView(
            context,
            initialState,
            catalog,
            palette(dark = true),
            commands,
        ).also { it.restoreNavigationDestination(navigationDestination) }

    override fun createShell(
        context: Context,
        productIdentity: ProductIdentity,
        settingsView: HostSettingsView,
        callbacks: HostUiCallbacks,
        palette: HostSettingsPalette,
        videoOutput: HostVideoOutput,
    ): HostUiShell =
        XcertPlayHostUiShell(context, settingsView, callbacks, palette, videoOutput)
}
