package com.geekplay.recovery

import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionControllerFailure

@JvmInline
value class ProjectionRecoveryCaseId(val value: Long)

data class ProjectionRecoveryTrigger(
    val failure: ProjectionControllerFailure,
)

enum class ProjectionRecoveryIneligibility {
    BACKEND_UNSUPPORTED,
    FAILURE_POINT_NOT_RECOVERABLE,
    FAILURE_KIND_NOT_RECOVERABLE,
    PLATFORM_UNSUPPORTED,
    PREFLIGHT_REJECTED,
}

sealed interface ProjectionRecoveryEligibility {
    data object Eligible : ProjectionRecoveryEligibility

    data class Ineligible(
        val reason: ProjectionRecoveryIneligibility,
        val detail: String? = null,
    ) : ProjectionRecoveryEligibility
}

data class ProjectionRecoveryTarget(
    val stableId: String,
    val label: String?,
)

data class ProjectionRecoveryPlan(
    val operationId: String,
    val backendId: String,
    val candidateSha256: String,
    val target: ProjectionRecoveryTarget?,
    val sourceMethod: ConnectionMethodKey,
    val resumeToken: String? = null,
) {
    init {
        require(operationId.isNotBlank()) { "Recovery operationId must not be blank" }
        require(backendId.isNotBlank()) { "Recovery backendId must not be blank" }
        require(candidateSha256.matches(SHA_256)) {
            "Recovery candidateSha256 must contain 64 lowercase hexadecimal characters"
        }
    }

    private companion object {
        val SHA_256 = Regex("^[0-9a-f]{64}$")
    }
}

sealed interface ProjectionRecoveryPreflightResult {
    data class Ready(
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryPreflightResult

    data class Rejected(
        val reason: ProjectionRecoveryIneligibility,
        val detail: String,
    ) : ProjectionRecoveryPreflightResult
}

enum class ProjectionRecoveryFailureDisposition {
    NO_ROLLBACK,
    AUTOMATIC_ROLLBACK,
    MANUAL_RECOVERY_REQUIRED,
}

data class ProjectionRecoveryFailure(
    val code: String,
    val detail: String,
    val disposition: ProjectionRecoveryFailureDisposition,
) {
    init {
        require(code.isNotBlank()) { "Recovery failure code must not be blank" }
        require(detail.isNotBlank()) { "Recovery failure detail must not be blank" }
    }
}

sealed interface ProjectionRecoveryActionResult {
    data object Succeeded : ProjectionRecoveryActionResult

    data class Failed(
        val failure: ProjectionRecoveryFailure,
    ) : ProjectionRecoveryActionResult
}

sealed interface ProjectionRecoveryInstallResult {
    data object Installed : ProjectionRecoveryInstallResult

    data class RebootRequired(
        val resumeToken: String,
    ) : ProjectionRecoveryInstallResult

    data class Failed(
        val failure: ProjectionRecoveryFailure,
    ) : ProjectionRecoveryInstallResult
}

enum class ProjectionRecoveryReleaseOutcome {
    COMPLETED,
    ROLLED_BACK,
    DECLINED,
}

interface ProjectionRecoveryBackend {
    val backendId: String

    fun classify(failure: ProjectionControllerFailure): ProjectionRecoveryEligibility

    fun preflight(
        caseId: ProjectionRecoveryCaseId,
        trigger: ProjectionRecoveryTrigger,
    ): ProjectionRecoveryPreflightResult

    fun startTemporaryTest(plan: ProjectionRecoveryPlan): ProjectionRecoveryActionResult

    fun requestHandoff(plan: ProjectionRecoveryPlan): ProjectionRecoveryActionResult

    fun install(plan: ProjectionRecoveryPlan): ProjectionRecoveryInstallResult

    fun rollback(plan: ProjectionRecoveryPlan): ProjectionRecoveryActionResult

    fun pendingResume(): ProjectionRecoveryPlan?

    fun resume(plan: ProjectionRecoveryPlan): ProjectionRecoveryActionResult

    fun release(
        plan: ProjectionRecoveryPlan,
        outcome: ProjectionRecoveryReleaseOutcome,
    ) = Unit
}

object UnavailableProjectionRecoveryBackend : ProjectionRecoveryBackend {
    override val backendId = "unavailable"

    override fun classify(
        failure: ProjectionControllerFailure,
    ): ProjectionRecoveryEligibility =
        ProjectionRecoveryEligibility.Ineligible(
            reason = ProjectionRecoveryIneligibility.PLATFORM_UNSUPPORTED,
            detail = "No projection recovery backend is available",
        )

    override fun preflight(
        caseId: ProjectionRecoveryCaseId,
        trigger: ProjectionRecoveryTrigger,
    ): ProjectionRecoveryPreflightResult =
        ProjectionRecoveryPreflightResult.Rejected(
            reason = ProjectionRecoveryIneligibility.PLATFORM_UNSUPPORTED,
            detail = "No projection recovery backend is available",
        )

    override fun startTemporaryTest(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult = unsupported()

    override fun requestHandoff(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult = unsupported()

    override fun install(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryInstallResult =
        ProjectionRecoveryInstallResult.Failed(unsupportedFailure())

    override fun rollback(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult = unsupported()

    override fun pendingResume(): ProjectionRecoveryPlan? = null

    override fun resume(
        plan: ProjectionRecoveryPlan,
    ): ProjectionRecoveryActionResult = unsupported()

    private fun unsupported(): ProjectionRecoveryActionResult =
        ProjectionRecoveryActionResult.Failed(unsupportedFailure())

    private fun unsupportedFailure(): ProjectionRecoveryFailure =
        ProjectionRecoveryFailure(
            code = "platform-unsupported",
            detail = "No projection recovery backend is available",
            disposition = ProjectionRecoveryFailureDisposition.NO_ROLLBACK,
        )
}
