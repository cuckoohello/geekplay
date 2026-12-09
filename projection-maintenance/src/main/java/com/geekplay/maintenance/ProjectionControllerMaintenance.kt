package com.geekplay.maintenance

import com.geekplay.projection.ConnectionMethodKey

enum class ProjectionControllerFirmwareKind {
    ORIGINAL,
    MANAGED,
    REPLACED,
    UNREADABLE,
}

/**
 * Neutral repair milestones a maintenance backend can report while it runs.
 *
 * Backends map their own script or protocol stages onto these values so hosts can render progress
 * without learning vendor vocabulary.
 */
enum class ProjectionControllerRepairStage {
    PREPARING,
    WAITING_FOR_PHONE,
    VERIFYING,
    BACKING_UP,
    STOPPING_SERVICE,
    WRITING_FIRMWARE,
    VERIFYING_FIRMWARE,
    STARTING_SERVICE,
    COMPLETED,
}

enum class ProjectionControllerServiceState {
    RUNNING,
    STOPPED,
    UNKNOWN,
}

data class ProjectionControllerMaintenanceSnapshot(
    val backendId: String,
    val rootAvailable: Boolean,
    val systemMountReadOnly: Boolean?,
    val serviceState: ProjectionControllerServiceState,
    val transportListenerAvailable: Boolean,
    val firmwareKind: ProjectionControllerFirmwareKind,
    val backupKind: ProjectionControllerFirmwareKind,
    val systemSha256: String?,
    val backupSha256: String?,
    val candidateSha256: String?,
    val operationPending: Boolean,
    val canRestoreOriginal: Boolean,
)

data class ProjectionControllerMaintenanceFailure(
    val code: String,
    val detail: String,
) {
    init {
        require(code.isNotBlank()) { "Maintenance failure code must not be blank" }
        require(detail.isNotBlank()) { "Maintenance failure detail must not be blank" }
    }
}

sealed interface ProjectionControllerInspectionResult {
    data class Ready(
        val snapshot: ProjectionControllerMaintenanceSnapshot,
    ) : ProjectionControllerInspectionResult

    data class Failed(
        val failure: ProjectionControllerMaintenanceFailure,
    ) : ProjectionControllerInspectionResult
}

sealed interface ProjectionControllerRestoreResult {
    data class Restored(
        val snapshot: ProjectionControllerMaintenanceSnapshot,
    ) : ProjectionControllerRestoreResult

    data class Failed(
        val failure: ProjectionControllerMaintenanceFailure,
    ) : ProjectionControllerRestoreResult
}

sealed interface ProjectionControllerRepairResult {
    data class Repaired(
        val snapshot: ProjectionControllerMaintenanceSnapshot,
    ) : ProjectionControllerRepairResult

    data class Failed(
        val failure: ProjectionControllerMaintenanceFailure,
    ) : ProjectionControllerRepairResult
}

interface ProjectionControllerMaintenanceBackend {
    val backendId: String

    fun inspectController(): ProjectionControllerInspectionResult

    fun repairController(
        sourceMethod: ConnectionMethodKey,
        onProgress: (ProjectionControllerRepairStage) -> Unit = {},
    ): ProjectionControllerRepairResult =
        ProjectionControllerRepairResult.Failed(
            ProjectionControllerMaintenanceFailure(
                code = "repair-unsupported",
                detail = "Controller repair is unavailable",
            ),
        )

    /**
     * Replaces the controller without a phone link validation.
     *
     * The settings page uses this when the user only needs the verified bundled controller
     * installed and the service restarted. The home repair offer keeps using [repairController]
     * so the candidate is still proven against the connected phone before the write.
     */
    fun replaceControllerDirectly(
        onProgress: (ProjectionControllerRepairStage) -> Unit = {},
    ): ProjectionControllerRepairResult =
        ProjectionControllerRepairResult.Failed(
            ProjectionControllerMaintenanceFailure(
                code = "direct-replace-unsupported",
                detail = "Direct controller replacement is unavailable",
            ),
        )

    fun restoreOriginalController(): ProjectionControllerRestoreResult
}
