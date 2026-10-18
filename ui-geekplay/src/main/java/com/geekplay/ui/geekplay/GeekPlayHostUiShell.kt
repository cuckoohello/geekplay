package com.geekplay.ui.geekplay

import android.content.Context
import com.geekplay.configuration.ProductIdentity
import com.geekplay.ui.host.BaseHostUiShell
import com.geekplay.ui.host.HostConnectionCommand
import com.geekplay.ui.host.HostConnectionHomeUi
import com.geekplay.ui.host.HostSettingsPalette
import com.geekplay.ui.host.HostSettingsView
import com.geekplay.ui.host.HostUiCallbacks
import com.geekplay.ui.host.HostUiShell
import com.geekplay.ui.host.HostVideoOutput
import com.geekplay.ui.host.HostWaitingUi

fun geekPlayHostPalette(dark: Boolean): HostSettingsPalette =
    if (dark) {
        HostSettingsPalette(
            background = 0xFF101412.toInt(),
            surface = 0xFF191C1A.toInt(),
            surfaceElevated = 0xFF272B28.toInt(),
            navigation = 0xFF1D201E.toInt(),
            toolbar = 0xFF101412.toInt(),
            primaryText = 0xFFE1E3DF.toInt(),
            secondaryText = 0xFFBFC9C2.toInt(),
            accent = 0xFF6CDBAC.toInt(),
            accentTrack = 0xFF005138.toInt(),
            accentSurface = 0xFF005138.toInt(),
            accentSurfaceText = 0xFF89F8C7.toInt(),
            outline = 0xFF89938C.toInt(),
            inactiveTrack = 0xFF404943.toInt(),
            buttonText = 0xFF003826.toInt(),
            danger = 0xFFFFB4AB.toInt(),
            warning = 0xFFFFB77D.toInt(),
            success = 0xFF6CDBAC.toInt(),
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
    waitingUi = HostConnectionHomeUi(
        context = context,
        productDisplayName = productIdentity.displayName,
        palette = palette,
        onOpenSettings = callbacks.onOpenSettings,
        onRetryConnection = callbacks.onRetryConnection,
        onConnectionCommand = callbacks.commands.connection,
    ),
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
) : HostWaitingUi by HostConnectionHomeUi(
    context = context,
    productDisplayName = productDisplayName,
    palette = palette,
    onOpenSettings = onOpenSettings,
    onRetryConnection = onRetryConnection,
    onConnectionCommand = onConnectionCommand,
)
