package com.geekplay

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.ui.host.HostDaytimeRunningLightUiState
import com.geekplay.ui.host.HostHeadUnitDiagnosticsUiState
import com.geekplay.ui.host.HostProjectionControllerMaintenanceUiState
import com.geekplay.ui.host.HostMaintenanceCommand
import java.io.Closeable

internal data class HostSettingsSupportUiState(
    val daytimeRunningLight: HostDaytimeRunningLightUiState,
    val headUnitDiagnostics: HostHeadUnitDiagnosticsUiState,
    val projectionControllerMaintenance: HostProjectionControllerMaintenanceUiState,
)

/**
 * Product-level settings support state shared by every protocol coordinator.
 *
 * Vehicle controls, read-only diagnostics and projection-controller maintenance do not acquire a
 * protocol session. This controller observes their existing single owners and exposes one mapped
 * UI snapshot plus narrow commands. It is deliberately not a protocol coordinator base class.
 */
internal class HostSettingsSupportController(
    private val context: Context,
    private val daytimeRunningLight: DaytimeRunningLightCoordinator,
    private val diagnostics: HeadUnitDiagnosticsCoordinator,
    private val maintenance: ProjectionControllerMaintenanceCoordinator,
    private val projectionPhase: () -> ProjectionPhase,
) : Closeable {
    private val lock = Any()
    private val observers = linkedSetOf<() -> Unit>()
    private val sourceObservations: List<Closeable>
    private var closed = false

    init {
        sourceObservations = listOf(
            daytimeRunningLight.observe {
                publish()
            },
            diagnostics.observe {
                publish()
            },
            maintenance.observe {
                publish()
            },
        )
    }

    fun observe(observer: () -> Unit): Closeable {
        synchronized(lock) {
            if (closed) return Closeable {}
            observers += observer
        }
        observer()
        return Closeable {
            synchronized(lock) {
                observers -= observer
            }
        }
    }

    fun uiState(): HostSettingsSupportUiState {
        val diagnosticsState = diagnostics.snapshot()
        val maintenanceState = maintenance.snapshot()
        return HostSettingsSupportUiState(
            daytimeRunningLight = daytimeRunningLight.state.toHostUiState(),
            headUnitDiagnostics = HeadUnitDiagnosticsUiStateMapper.map(
                context = context,
                supported = diagnosticsState.supported,
                loading = diagnosticsState.loading,
                failed = diagnosticsState.failed,
                snapshot = diagnosticsState.snapshot,
            ),
            projectionControllerMaintenance =
                ProjectionControllerMaintenanceUiStateMapper.map(
                    context = context,
                    supported = maintenanceState.supported,
                    projectionPhase = projectionPhase(),
                    loading = maintenanceState.loading,
                    failure = maintenanceState.failureType,
                    snapshot = maintenanceState.snapshot,
                ),
        )
    }

    fun refreshDaytimeRunningLight(): DaytimeRunningLightCommandResult =
        daytimeRunningLight.refresh()

    fun setDaytimeRunningLightEnabled(enabled: Boolean): DaytimeRunningLightCommandResult =
        daytimeRunningLight.setEnabled(enabled)

    fun refreshHeadUnitDiagnostics(): Boolean = diagnostics.refresh()

    fun inspectProjectionController(): Boolean = maintenance.inspect()

    fun canRestoreOriginalProjectionController(): Boolean {
        val state = maintenance.snapshot()
        return projectionPhase() == ProjectionPhase.IDLE &&
            !state.loading &&
            state.snapshot?.canRestoreOriginal == true
    }

    fun canRepairProjectionController(): Boolean =
        maintenance.canRepairProjectionController(projectionPhase())

    fun repairProjectionController(sourceMethod: ConnectionMethodKey): Boolean =
        maintenance.repairIfAllowed(projectionPhase(), sourceMethod)

    fun restoreOriginalProjectionController(): Boolean =
        maintenance.restoreOriginalIfAllowed(projectionPhase())

    fun submitMaintenance(
        command: HostMaintenanceCommand,
        selectedMethod: ConnectionMethodKey? = null,
        onRepairRequested: () -> Unit = {},
        onRestoreRequested: () -> Unit,
        onExitRequested: () -> Unit,
        onExternalActivityFailure: (Throwable) -> Unit,
    ) {
        when (command) {
            HostMaintenanceCommand.OpenBluetoothSettings ->
                openActivity(
                    Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                    onExternalActivityFailure,
                )
            HostMaintenanceCommand.OpenApplicationSettings ->
                openActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:${context.packageName}"),
                    ),
                    onExternalActivityFailure,
                )
            HostMaintenanceCommand.RefreshHeadUnitDiagnostics ->
                refreshHeadUnitDiagnostics()
            HostMaintenanceCommand.RefreshProjectionControllerMaintenance ->
                inspectProjectionController()
            HostMaintenanceCommand.RepairProjectionController ->
                if (selectedMethod != null) onRepairRequested()
            HostMaintenanceCommand.RestoreOriginalProjectionController ->
                onRestoreRequested()
            HostMaintenanceCommand.ExitApplication ->
                onExitRequested()
            HostMaintenanceCommand.EnableMicrophone,
            HostMaintenanceCommand.EnableNotificationControls -> Unit // Handled by the Activity result owner.
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            observers.clear()
        }
        sourceObservations.forEach(Closeable::close)
    }

    private fun publish() {
        val subscribers = synchronized(lock) {
            if (closed) return
            observers.toList()
        }
        subscribers.forEach { observer ->
            runCatching(observer)
        }
    }

    private fun openActivity(
        intent: Intent,
        onFailure: (Throwable) -> Unit,
    ) {
        runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure(onFailure)
    }
}
