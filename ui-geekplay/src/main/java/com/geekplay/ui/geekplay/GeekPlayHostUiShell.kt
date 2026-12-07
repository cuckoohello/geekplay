package com.geekplay.ui.geekplay

import android.content.Context
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.HostAppearance
import com.geekplay.ui.host.BaseHostUiShell
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionHomeUi
import com.geekplay.ui.host.HostConnectionSetupAction
import com.geekplay.ui.host.HostMaintenanceCommand
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostWaitingUi

fun geekPlayHostPalette(context: Context, appearance: HostAppearance): HostSettingsPalette =
    geekPlayHostPalette(appearance.resolveDark(
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES,
    ))

fun geekPlayHostPalette(dark: Boolean): HostSettingsPalette =
    if (dark) {
        HostSettingsPalette(
            background = 0xFF0A0F0D.toInt(),
            surface = 0xFF151A17.toInt(),
            surfaceElevated = 0xFF202622.toInt(),
            navigation = 0xFF111714.toInt(),
            toolbar = 0xFF0A0F0D.toInt(),
            primaryText = 0xFFF1F4F0.toInt(),
            secondaryText = 0xFFAEB8B1.toInt(),
            accent = 0xFF5CD692.toInt(),
            accentTrack = 0xFF174D37.toInt(),
            accentSurface = 0xFF173C2E.toInt(),
            accentSurfaceText = 0xFFC8F8DF.toInt(),
            outline = 0xFF48534C.toInt(),
            inactiveTrack = 0xFF343D38.toInt(),
            buttonText = 0xFF003826.toInt(),
            danger = 0xFFFFB4AB.toInt(),
            warning = 0xFFFFB77D.toInt(),
            success = 0xFF5CD692.toInt(),
        )
    } else {
        HostSettingsPalette(
            background = 0xFFFBFDF9.toInt(),
            surface = 0xFFF4F7F3.toInt(),
            surfaceElevated = 0xFFE8EBE7.toInt(),
            navigation = 0xFFEEF1ED.toInt(),
            toolbar = 0xFFFBFDF9.toInt(),
            primaryText = 0xFF191C1A.toInt(),
            secondaryText = 0xFF404943.toInt(),
            accent = 0xFF006C4C.toInt(),
            accentTrack = 0xFF89F8C7.toInt(),
            accentSurface = 0xFF89F8C7.toInt(),
            accentSurfaceText = 0xFF002115.toInt(),
            outline = 0xFF707973.toInt(),
            inactiveTrack = 0xFFBFC9C2.toInt(),
            buttonText = 0xFFFFFFFF.toInt(),
            danger = 0xFFBA1A1A.toInt(),
            warning = 0xFF8C4A00.toInt(),
            success = 0xFF006C4C.toInt(),
        )
    }

class GeekPlayHostUiShell(
    context: Context,
    productIdentity: ProductIdentity,
    settingsView: HostSettingsView,
    callbacks: HostUiCallbacks,
    palette: HostSettingsPalette,
    videoOutput: HostVideoOutput,
) : BaseHostUiShell(
    context = context,
    settingsUi = settingsView,
    callbacks = callbacks,
    waitingUiFactory = { palette -> HostConnectionHomeUi(
        context = context,
        productDisplayName = productIdentity.displayName,
        palette = palette,
        onOpenSettings = callbacks.onOpenSettings,
        onRetryConnection = callbacks.onRetryConnection,
        onConnectionCommand = callbacks.commands.connection,
        onOpenSoftwareUpdates = callbacks.onOpenSoftwareUpdates,
        onOpenHeadUnitCheck = { callbacks.commands.maintenance(HostMaintenanceCommand.OpenHeadUnitCheck) },
        onSetupAction = { action ->
            when (action) {
                HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS ->
                    callbacks.commands.maintenance(HostMaintenanceCommand.OpenBluetoothSettings)
                HostConnectionSetupAction.OPEN_WIFI_SETTINGS ->
                    callbacks.commands.maintenance(HostMaintenanceCommand.OpenWifiSettings)
                HostConnectionSetupAction.OPEN_HOTSPOT_SETTINGS ->
                    callbacks.commands.maintenance(HostMaintenanceCommand.OpenHotspotSettings)
                HostConnectionSetupAction.OPEN_LOCATION_SETTINGS ->
                    callbacks.commands.maintenance(HostMaintenanceCommand.OpenLocationSettings)
            }
        },
    ) },
    palette = palette,
    videoOutput = videoOutput,
)

class GeekPlayWaitingUi(
    context: Context,
    productDisplayName: String = "GeekPlay",
    palette: HostSettingsPalette = geekPlayHostPalette(dark = true),
    onOpenSettings: () -> Unit,
    onRetryConnection: () -> Unit = {},
    onConnectionCommand: (HostConnectionCommand) -> Unit = {},
    onSetupAction: (HostConnectionSetupAction) -> Unit = {},
) : HostWaitingUi by HostConnectionHomeUi(
    context = context,
    productDisplayName = productDisplayName,
    palette = palette,
    onOpenSettings = onOpenSettings,
    onRetryConnection = onRetryConnection,
    onConnectionCommand = onConnectionCommand,
    onSetupAction = onSetupAction,
)
