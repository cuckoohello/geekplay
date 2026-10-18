package com.geekplay.ui.host

import android.content.Context
import android.content.res.Configuration
import android.view.View
import com.geekplay.configuration.HostSettings
import com.geekplay.configuration.HostUiId
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.ProjectionAudioSettings
import com.geekplay.configuration.ProjectionPerformanceSettings
import com.geekplay.configuration.ProjectionNetworkSettings
import com.geekplay.projection.ProtocolSettingsChange
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.configuration.WirelessHotspotMode
import java.io.Closeable

/**
 * Opaque protocol-owned settings presentation state transported by the generic host.
 *
 * A protocol may opt into an existing host semantic editor without exposing its private fields to
 * UI packs. New protocols using existing settings primitives do not require generic model changes.
 */
interface HostProtocolSettingsUiState {
    val editor: HostSafeAreaEditorUiState?
        get() = null

    /**
     * Stable fields that require rebuilding a settings page.
     *
     * Frequently changing values such as meter levels stay in the full state and are refreshed
     * through protocol-owned item models without forcing a layout rebuild.
     */
    val structureKey: Any
        get() = this
}

data object EmptyHostProtocolSettingsUiState : HostProtocolSettingsUiState

data class HostSettingsUiState(
    val productIdentity: ProductIdentity,
    val draft: ProductSettings,
    val protocolSettings: ProtocolSettingsSnapshot = ProtocolSettingsSnapshot.EMPTY,
    val protocolSettingsContributions: HostProtocolSettingsContributionCatalog =
        HostProtocolSettingsContributionCatalog.EMPTY,
    val protocolUiState: HostProtocolSettingsUiState =
        EmptyHostProtocolSettingsUiState,
    val availableHotspotModes: List<WirelessHotspotMode>,
    val hotspotSummary: String,
    val manualHotspotError: String?,
    val daytimeRunningLight: HostDaytimeRunningLightUiState =
        HostDaytimeRunningLightUiState(),
    val headUnitDiagnostics: HostHeadUnitDiagnosticsUiState =
        HostHeadUnitDiagnosticsUiState(),
    val projectionControllerMaintenance: HostProjectionControllerMaintenanceUiState =
        HostProjectionControllerMaintenanceUiState(),
    val appVersionName: String,
    val canExitApplication: Boolean,
    val connection: HostConnectionUiState = HostConnectionUiState(),
)

interface HostSettingsView : Closeable {
    val view: View

    fun render(state: HostSettingsUiState)

    fun navigateBack(): Boolean = false

    fun navigationDestination(): String? = null

    fun restoreNavigationDestination(destination: String?) = Unit
}

object HostSettingsViewFactory {
    fun create(
        catalog: HostUiCatalog,
        context: Context,
        mode: HostUiId,
        initialState: HostSettingsUiState,
        navigationDestination: String? = null,
        commands: HostCommandCallbacks,
    ): HostSettingsView {
        return catalog.require(mode).createSettingsView(
            catalog = catalog,
            context = context,
            initialState = initialState,
            navigationDestination = navigationDestination,
            commands = commands,
        )
    }
}

internal fun Configuration.isSystemDarkMode(): Boolean =
    uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

data class HostSettingsPalette(
    val background: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val navigation: Int,
    val toolbar: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val accentTrack: Int,
    val accentSurface: Int,
    val accentSurfaceText: Int,
    val outline: Int,
    val inactiveTrack: Int,
    val buttonText: Int,
    val danger: Int,
    val warning: Int,
    val success: Int,
)
