package com.geekplay.maintenance

import com.geekplay.projection.ConnectionMethodKey

data class ProjectionControllerOperationTarget(
    val stableId: String,
    val label: String?,
)

data class ProjectionControllerOperationPlan(
    val operationId: String,
    val backendId: String,
    val candidateSha256: String,
    val target: ProjectionControllerOperationTarget?,
    val sourceMethod: ConnectionMethodKey,
) {
    init {
        require(operationId.isNotBlank()) { "Operation ID must not be blank" }
        require(backendId.isNotBlank()) { "Maintenance backend ID must not be blank" }
        require(candidateSha256.matches(SHA_256)) {
            "Candidate SHA-256 must contain 64 lowercase hexadecimal characters"
        }
    }

    private companion object {
        val SHA_256 = Regex("^[0-9a-f]{64}$")
    }
}

enum class ProjectionControllerOperationFailureDisposition {
    NO_ROLLBACK,
    AUTOMATIC_ROLLBACK,
    MANUAL_INTERVENTION_REQUIRED,
}

data class ProjectionControllerOperationFailure(
    val code: String,
    val detail: String,
    val disposition: ProjectionControllerOperationFailureDisposition,
) {
    init {
        require(code.isNotBlank()) { "Operation failure code must not be blank" }
        require(detail.isNotBlank()) { "Operation failure detail must not be blank" }
    }
}

sealed interface ProjectionControllerOperationActionResult {
    data object Succeeded : ProjectionControllerOperationActionResult

    data class Failed(
        val failure: ProjectionControllerOperationFailure,
    ) : ProjectionControllerOperationActionResult
}

sealed interface ProjectionControllerOperationInstallResult {
    data object Installed : ProjectionControllerOperationInstallResult

    data object RebootRequired : ProjectionControllerOperationInstallResult

    data class Failed(
        val failure: ProjectionControllerOperationFailure,
    ) : ProjectionControllerOperationInstallResult
}
