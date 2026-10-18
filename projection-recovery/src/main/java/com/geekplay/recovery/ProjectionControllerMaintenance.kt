package com.geekplay.recovery

enum class ProjectionControllerFirmwareKind {
    ORIGINAL,
    MANAGED,
    REPLACED,
    UNREADABLE,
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
    val recoveryOperationPending: Boolean,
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

interface ProjectionControllerMaintenanceBackend {
    val backendId: String

    fun inspectController(): ProjectionControllerInspectionResult

    fun restoreOriginalController(): ProjectionControllerRestoreResult
}
