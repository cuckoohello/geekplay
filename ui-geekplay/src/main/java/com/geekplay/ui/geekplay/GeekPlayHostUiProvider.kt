package com.geekplay.ui.geekplay

import android.content.Context
import android.content.res.Configuration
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
import com.geekplay.ui.host.HostUiThemePack
import com.geekplay.ui.host.HostVideoOutput

/**
 * Canonical GeekPlay experience consuming one visual theme pack.
 *
 * Most additional product UIs can register another [HostUiThemePack] through this provider instead
 * of copying the connection home, settings hierarchy or command handling.
 */
class GeekPlayExperienceProvider(
    private val theme: HostUiThemePack,
    override val settingsKeepSystemBarsVisible: Boolean,
    override val settingsPersistImmediately: Boolean = true,
    override val freshInstallDefault: Boolean = false,
) : HostUiProvider {
    override val id: HostUiId
        get() = theme.id
    override val displayName: String
        get() = theme.displayName
    override val settingsAccessibilityLabel: String
        get() = theme.settingsAccessibilityLabel
    override fun palette(dark: Boolean): HostSettingsPalette = theme.palette(dark)

    override fun createSettingsView(
        catalog: HostUiCatalog,
        context: Context,
        initialState: HostSettingsUiState,
        navigationDestination: String?,
        commands: HostCommandCallbacks,
    ): HostSettingsView =
        GeekPlayHostSettingsView(
            context,
            initialState,
            catalog,
            palette(
                initialState.draft.host.appearance.resolveDark(
                    context.resources.configuration.isSystemDarkMode(),
                ),
            ),
            commands,
            persistChanges = settingsPersistImmediately,
        ).also { it.restoreNavigationDestination(navigationDestination) }

    override fun createShell(
        context: Context,
        productIdentity: ProductIdentity,
        settingsView: HostSettingsView,
        callbacks: HostUiCallbacks,
        palette: HostSettingsPalette,
        videoOutput: HostVideoOutput,
    ): HostUiShell =
        GeekPlayHostUiShell(
            context,
            productIdentity,
            settingsView,
            callbacks,
            palette,
            videoOutput,
        )
}

val GeekPlayHostUiProvider: HostUiProvider = GeekPlayExperienceProvider(
    theme = HostUiThemePack(
        id = HostUiId("geekplay"),
        displayName = "GeekPlay",
        settingsAccessibilityLabel = "GeekPlay layout",
        lightPalette = geekPlayHostPalette(dark = false),
        darkPalette = geekPlayHostPalette(dark = true),
    ),
    settingsKeepSystemBarsVisible = true,
    freshInstallDefault = true,
)

private fun Configuration.isSystemDarkMode(): Boolean =
    uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
