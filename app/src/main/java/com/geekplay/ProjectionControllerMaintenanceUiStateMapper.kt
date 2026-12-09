package com.geekplay

import android.content.Context
import com.geekplay.application.ProjectionPhase
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerServiceState
import com.geekplay.ui.host.HostDiagnosticRow
import com.geekplay.ui.host.HostProjectionControllerMaintenanceUiState

internal object ProjectionControllerMaintenanceUiStateMapper {
    fun map(
        context: Context,
        supported: Boolean,
        projectionPhase: ProjectionPhase,
        loading: Boolean,
        failure: String?,
        failureDetail: String? = null,
        snapshot: ProjectionControllerMaintenanceSnapshot?,
        progressStage: ProjectionControllerRepairStage? = null,
    ): HostProjectionControllerMaintenanceUiState {
        if (!supported) return HostProjectionControllerMaintenanceUiState()
        val idle = projectionPhase == ProjectionPhase.IDLE
        val stageLabel = progressStage?.let { stage ->
            ProjectionControllerRepairUiMapper.progress(
                context = context,
                stage = stage,
                failed = false,
            ).stageLabel
        }.orEmpty()
        val baseStatus = when {
            loading && progressStage != null -> {
                context.getString(R.string.projection_controller_maintenance_repairing) +
                    " · " + stageLabel
            }
            loading -> context.getString(R.string.projection_controller_maintenance_loading)
            failure != null -> context.getString(R.string.projection_controller_maintenance_failed)
            snapshot == null -> context.getString(R.string.projection_controller_maintenance_not_inspected)
            !idle -> context.getString(R.string.projection_controller_maintenance_stop_projection)
            else -> context.getString(R.string.projection_controller_maintenance_ready)
        }
        return HostProjectionControllerMaintenanceUiState(
            supported = true,
            loading = loading,
            status = baseStatus.let { status ->
                if (failure == null) {
                    status
                } else {
                    // Keep the backend detail: it names the failing firmware stage.
                    val reason = failureDetail?.trim().orEmpty().let {
                        if (it.isEmpty() || it == failure) failure else "$failure: $it"
                    }
                    "$status (${reason.take(160)})"
                }
            },
            rows = snapshot?.let { value ->
                listOf(
                    HostDiagnosticRow(
                        context.getString(R.string.projection_controller_firmware),
                        context.firmware(value.firmwareKind),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.projection_controller_original_backup),
                        context.firmware(value.backupKind),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.projection_controller_service),
                        context.service(value.serviceState),
                    ),
                    HostDiagnosticRow(
                        context.getString(R.string.projection_controller_listener),
                        context.getString(
                            if (value.transportListenerAvailable) {
                                R.string.projection_controller_observed
                            } else {
                                R.string.projection_controller_not_observed
                            },
                        ),
                    ),
                )
            }.orEmpty(),
            canRepair =
                canRepairProjectionController(
                    projectionPhase = projectionPhase,
                    loading = loading,
                    snapshot = snapshot,
                ),
            canRestoreOriginal =
                canRestoreOriginalProjectionController(
                    projectionPhase = projectionPhase,
                    loading = loading,
                    snapshot = snapshot,
                ),
            progressLabel = stageLabel.takeIf { loading }.orEmpty(),
        )
    }

    private fun Context.firmware(kind: ProjectionControllerFirmwareKind): String =
        getString(
            when (kind) {
                ProjectionControllerFirmwareKind.ORIGINAL ->
                    R.string.projection_controller_firmware_original
                ProjectionControllerFirmwareKind.MANAGED ->
                    R.string.projection_controller_firmware_managed
                ProjectionControllerFirmwareKind.REPLACED ->
                    R.string.projection_controller_firmware_replaced
                ProjectionControllerFirmwareKind.UNREADABLE ->
                    R.string.projection_controller_firmware_unreadable
            },
        )

    private fun Context.service(state: ProjectionControllerServiceState): String =
        getString(
            when (state) {
                ProjectionControllerServiceState.RUNNING ->
                    R.string.projection_controller_service_running
                ProjectionControllerServiceState.STOPPED ->
                    R.string.projection_controller_service_stopped
                ProjectionControllerServiceState.UNKNOWN ->
                    R.string.projection_controller_service_unknown
            },
        )
}
