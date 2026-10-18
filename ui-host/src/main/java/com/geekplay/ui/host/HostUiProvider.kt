package com.geekplay.ui.host

import android.content.Context
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductIdentity
import java.util.Collections

/**
 * Visual identity for a UI that reuses an existing experience hierarchy.
 *
 * A theme pack cannot change connection commands, settings apply policy or session ownership.
 * Experience modules explicitly decide which hierarchy consumes the pack.
 */
class HostUiThemePack(
    val id: HostUiId,
    val displayName: String,
    val settingsAccessibilityLabel: String,
    private val lightPalette: HostSettingsPalette,
    private val darkPalette: HostSettingsPalette,
) {
    init {
        require(displayName.isNotBlank() && displayName == displayName.trim())
        require(
            settingsAccessibilityLabel.isNotBlank() &&
                settingsAccessibilityLabel == settingsAccessibilityLabel.trim(),
        )
    }

    fun palette(dark: Boolean): HostSettingsPalette =
        if (dark) darkPalette else lightPalette
}

interface HostUiProvider {
    val id: HostUiId
    val freshInstallDefault: Boolean
        get() = false
    val displayName: String
    val settingsAccessibilityLabel: String
    val settingsKeepSystemBarsVisible: Boolean
    val settingsPersistImmediately: Boolean
        get() = false

    fun palette(dark: Boolean): HostSettingsPalette

    fun createSettingsView(
        catalog: HostUiCatalog,
        context: Context,
        initialState: HostSettingsUiState,
        navigationDestination: String?,
        commands: HostCommandCallbacks,
    ): HostSettingsView

    fun createShell(
        context: Context,
        productIdentity: ProductIdentity,
        settingsView: HostSettingsView,
        callbacks: HostUiCallbacks,
        palette: HostSettingsPalette,
        videoOutput: HostVideoOutput,
    ): HostUiShell
}

class HostUiCatalog(
    providers: List<HostUiProvider>,
) {
    val providers: List<HostUiProvider> =
        Collections.unmodifiableList(ArrayList(providers))
    private val byId: Map<HostUiId, HostUiProvider>

    val freshInstallId: HostUiId

    init {
        require(this.providers.map { it.id }.distinct().size == this.providers.size) {
            "Duplicate host UI provider registration"
        }
        val declaredDefaults = this.providers.filter(HostUiProvider::freshInstallDefault)
        require(declaredDefaults.size <= 1) {
            "Multiple host UI providers are marked as the fresh-install default"
        }
        val defaultProvider = requireNotNull(declaredDefaults.singleOrNull()) {
            "A host UI catalog requires exactly one fresh-install default"
        }
        freshInstallId = defaultProvider.id
        byId = this.providers.associateBy { it.id }
    }

    fun require(id: HostUiId): HostUiProvider =
        requireNotNull(byId[id]) { "No host UI provider registered for ${id.value}" }

    fun find(id: HostUiId): HostUiProvider? = byId[id]

    fun options(): List<Pair<HostUiId, String>> =
        providers.map { it.id to it.displayName }
}
