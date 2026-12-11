package com.geekplay.ui.geekplay

import android.content.Context
import com.geekplay.configuration.ProductIdentity
import com.geekplay.configuration.HostAppearance
import com.geekplay.ui.host.BaseHostUiShell
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionHomeUi
import com.geekplay.ui.host.HostHomeStyle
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
            background = 0xFF151515.toInt(),
            surface = 0xFF222222.toInt(),
            surfaceElevated = 0xFF373737.toInt(),
            navigation = 0xFF151515.toInt(),
            toolbar = 0xFF151515.toInt(),
            primaryText = 0xFFFFFFFF.toInt(),
            secondaryText = 0xFFBDBDBD.toInt(),
            accent = 0xFF3CBBFF.toInt(),
            accentTrack = 0xFF00E7C0.toInt(),
            accentSurface = 0xFF003A4D.toInt(),
            accentSurfaceText = 0xFFB3E5FC.toInt(),
            outline = 0xFF4C4C4C.toInt(),
            inactiveTrack = 0xFF404040.toInt(),
            buttonText = 0xFF001A33.toInt(),
            danger = 0xFFFF6B6B.toInt(),
            warning = 0xFFFFB74D.toInt(),
            success = 0xFF00E7C0.toInt(),
        )
    } else {
        HostSettingsPalette(
            background = 0xFFFFFFFF.toInt(),
            surface = 0xFFF5F5F5.toInt(),
            surfaceElevated = 0xFFEEEEEE.toInt(),
            navigation = 0xFFFFFFFF.toInt(),
            toolbar = 0xFFFFFFFF.toInt(),
            primaryText = 0xFF151515.toInt(),
            secondaryText = 0xFF616161.toInt(),
            accent = 0xFF1497F5.toInt(),
            accentTrack = 0xFF00BB9E.toInt(),
            accentSurface = 0xFFE1F5FE.toInt(),
            accentSurfaceText = 0xFF003A5C.toInt(),
            outline = 0xFFBDBDBD.toInt(),
            inactiveTrack = 0xFFBDBDBD.toInt(),
            buttonText = 0xFF001A33.toInt(),
            danger = 0xFFD32F2F.toInt(),
            warning = 0xFFB45309.toInt(),
            success = 0xFF00796B.toInt(),
        )
    }

class GeekPlayHostUiShell(
    context: Context,
    productIdentity: ProductIdentity,
    settingsView: HostSettingsView,
    callbacks: HostUiCallbacks,
    palette: HostSettingsPalette,
    videoOutput: HostVideoOutput,
    homeStyle: HostHomeStyle = HostHomeStyle.HANDHELD,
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
        style = homeStyle,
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
    homeStyle: HostHomeStyle = HostHomeStyle.HANDHELD,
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
    style = homeStyle,
)
