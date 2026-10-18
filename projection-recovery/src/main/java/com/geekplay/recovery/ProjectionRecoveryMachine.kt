package com.geekplay.recovery

enum class ProjectionRecoveryStage {
    IDLE,
    CLASSIFYING,
    INELIGIBLE,
    PREFLIGHT,
    AWAIT_CONFIRMATION,
    STOPPING_PROJECTION,
    TEMPORARY_TEST,
    HANDOFF,
    INSTALL,
    REBOOT_PENDING,
    RESUME,
    RECONNECT,
    ROLLBACK,
    COMPLETE,
    FAILED,
}

sealed interface ProjectionRecoveryState {
    val stage: ProjectionRecoveryStage

    data object Idle : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.IDLE
    }

    data class Classifying(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.CLASSIFYING
    }

    data class Ineligible(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
        val reason: ProjectionRecoveryIneligibility,
        val detail: String?,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.INELIGIBLE
    }

    data class Preflight(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.PREFLIGHT
    }

    data class AwaitConfirmation(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.AWAIT_CONFIRMATION
    }

    data class StoppingProjection(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.STOPPING_PROJECTION
    }

    data class TemporaryTest(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.TEMPORARY_TEST
    }

    data class Handoff(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.HANDOFF
    }

    data class Install(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.INSTALL
    }

    data class RebootPending(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.REBOOT_PENDING
    }

    data class Resume(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.RESUME
    }

    data class Reconnect(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.RECONNECT
    }

    data class Rollback(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
        val failedStage: ProjectionRecoveryStage,
        val failure: ProjectionRecoveryFailure,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.ROLLBACK
    }

    data class Complete(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.COMPLETE
    }

    data class Failed(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan?,
        val failedStage: ProjectionRecoveryStage,
        val failure: ProjectionRecoveryFailure,
        val manualRecoveryRequired: Boolean,
    ) : ProjectionRecoveryState {
        override val stage = ProjectionRecoveryStage.FAILED
    }
}

fun ProjectionRecoveryState.sourceMethodOrNull():
    com.geekplay.projection.ConnectionMethodKey? =
    when (this) {
        is ProjectionRecoveryState.Classifying -> trigger.failure.connectionMethod
        is ProjectionRecoveryState.Preflight -> trigger.failure.connectionMethod
        is ProjectionRecoveryState.AwaitConfirmation -> trigger.failure.connectionMethod
        is ProjectionRecoveryState.StoppingProjection -> plan.sourceMethod
        is ProjectionRecoveryState.TemporaryTest -> plan.sourceMethod
        is ProjectionRecoveryState.Handoff -> plan.sourceMethod
        is ProjectionRecoveryState.Install -> plan.sourceMethod
        is ProjectionRecoveryState.RebootPending -> plan.sourceMethod
        is ProjectionRecoveryState.Resume -> plan.sourceMethod
        is ProjectionRecoveryState.Reconnect -> plan.sourceMethod
        is ProjectionRecoveryState.Rollback -> plan?.sourceMethod
        is ProjectionRecoveryState.Failed -> plan?.sourceMethod
        is ProjectionRecoveryState.Complete -> plan.sourceMethod
        ProjectionRecoveryState.Idle,
        is ProjectionRecoveryState.Ineligible,
        -> null
    }

sealed interface ProjectionRecoveryEvent {
    data class ObserveFailure(
        val trigger: ProjectionRecoveryTrigger,
    ) : ProjectionRecoveryEvent

    data class Classified(
        val caseId: ProjectionRecoveryCaseId,
        val eligibility: ProjectionRecoveryEligibility,
    ) : ProjectionRecoveryEvent

    data class PreflightFinished(
        val caseId: ProjectionRecoveryCaseId,
        val result: ProjectionRecoveryPreflightResult,
    ) : ProjectionRecoveryEvent

    data class Confirm(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class Decline(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class ProjectionStopped(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class TemporaryTestSucceeded(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class HandoffSucceeded(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class InstallFinished(
        val caseId: ProjectionRecoveryCaseId,
        val result: ProjectionRecoveryInstallResult,
    ) : ProjectionRecoveryEvent

    data class ResumePending(
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEvent

    data class ResumeSucceeded(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class ReconnectSucceeded(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class ActionFailed(
        val caseId: ProjectionRecoveryCaseId,
        val failure: ProjectionRecoveryFailure,
    ) : ProjectionRecoveryEvent

    data class RollbackSucceeded(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data class RollbackFailed(
        val caseId: ProjectionRecoveryCaseId,
        val failure: ProjectionRecoveryFailure,
    ) : ProjectionRecoveryEvent

    data class ManualRecoveryCompleted(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEvent

    data object Reset : ProjectionRecoveryEvent
}

sealed interface ProjectionRecoveryEffect {
    data class Classify(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
    ) : ProjectionRecoveryEffect

    data class RunPreflight(
        val caseId: ProjectionRecoveryCaseId,
        val trigger: ProjectionRecoveryTrigger,
    ) : ProjectionRecoveryEffect

    data class StopProjection(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class StartTemporaryTest(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class RequestHandoff(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class Install(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class PersistRebootPending(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class Resume(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class Reconnect(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class Rollback(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    ) : ProjectionRecoveryEffect

    data class ReleaseRecoveryOwnership(
        val caseId: ProjectionRecoveryCaseId,
    ) : ProjectionRecoveryEffect
}

class ProjectionRecoveryMachine {
    private var nextCaseId = 0L
    private var currentState: ProjectionRecoveryState = ProjectionRecoveryState.Idle

    val state: ProjectionRecoveryState
        @Synchronized get() = currentState

    @Synchronized
    fun dispatch(event: ProjectionRecoveryEvent): List<ProjectionRecoveryEffect> {
        val transition = reduce(currentState, event) ?: return emptyList()
        currentState = transition.state
        return transition.effects
    }

    private fun reduce(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent,
    ): Transition? = when (event) {
        is ProjectionRecoveryEvent.ObserveFailure -> observeFailure(state, event)
        is ProjectionRecoveryEvent.Classified -> classified(state, event)
        is ProjectionRecoveryEvent.PreflightFinished -> preflightFinished(state, event)
        is ProjectionRecoveryEvent.Confirm -> confirm(state, event)
        is ProjectionRecoveryEvent.Decline -> decline(state, event)
        is ProjectionRecoveryEvent.ProjectionStopped -> projectionStopped(state, event)
        is ProjectionRecoveryEvent.TemporaryTestSucceeded ->
            temporaryTestSucceeded(state, event)
        is ProjectionRecoveryEvent.HandoffSucceeded -> handoffSucceeded(state, event)
        is ProjectionRecoveryEvent.InstallFinished -> installFinished(state, event)
        is ProjectionRecoveryEvent.ResumePending -> resumePending(state, event)
        is ProjectionRecoveryEvent.ResumeSucceeded -> resumeSucceeded(state, event)
        is ProjectionRecoveryEvent.ReconnectSucceeded -> reconnectSucceeded(state, event)
        is ProjectionRecoveryEvent.ActionFailed -> actionFailed(state, event)
        is ProjectionRecoveryEvent.RollbackSucceeded -> rollbackSucceeded(state, event)
        is ProjectionRecoveryEvent.RollbackFailed -> rollbackFailed(state, event)
        is ProjectionRecoveryEvent.ManualRecoveryCompleted ->
            manualRecoveryCompleted(state, event)
        ProjectionRecoveryEvent.Reset -> reset(state)
    }

    private fun observeFailure(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ObserveFailure,
    ): Transition? {
        if (state !is ProjectionRecoveryState.Idle) return null
        val caseId = ProjectionRecoveryCaseId(++nextCaseId)
        return transition(
            ProjectionRecoveryState.Classifying(caseId, event.trigger),
            ProjectionRecoveryEffect.Classify(caseId, event.trigger),
        )
    }

    private fun classified(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.Classified,
    ): Transition? {
        val classifying = state as? ProjectionRecoveryState.Classifying
            ?: return null
        if (classifying.caseId != event.caseId) return null
        return when (val eligibility = event.eligibility) {
            ProjectionRecoveryEligibility.Eligible -> transition(
                ProjectionRecoveryState.Preflight(
                    classifying.caseId,
                    classifying.trigger,
                ),
                ProjectionRecoveryEffect.RunPreflight(
                    classifying.caseId,
                    classifying.trigger,
                ),
            )
            is ProjectionRecoveryEligibility.Ineligible -> transition(
                ProjectionRecoveryState.Ineligible(
                    caseId = classifying.caseId,
                    trigger = classifying.trigger,
                    reason = eligibility.reason,
                    detail = eligibility.detail,
                ),
            )
        }
    }

    private fun preflightFinished(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.PreflightFinished,
    ): Transition? {
        val preflight = state as? ProjectionRecoveryState.Preflight ?: return null
        if (preflight.caseId != event.caseId) return null
        return when (val result = event.result) {
            is ProjectionRecoveryPreflightResult.Ready -> transition(
                ProjectionRecoveryState.AwaitConfirmation(
                    caseId = preflight.caseId,
                    trigger = preflight.trigger,
                    plan = result.plan,
                ),
            )
            is ProjectionRecoveryPreflightResult.Rejected -> transition(
                ProjectionRecoveryState.Ineligible(
                    caseId = preflight.caseId,
                    trigger = preflight.trigger,
                    reason = result.reason,
                    detail = result.detail,
                ),
            )
        }
    }

    private fun confirm(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.Confirm,
    ): Transition? {
        val awaiting = state as? ProjectionRecoveryState.AwaitConfirmation ?: return null
        if (awaiting.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.StoppingProjection(
                caseId = awaiting.caseId,
                trigger = awaiting.trigger,
                plan = awaiting.plan,
            ),
            ProjectionRecoveryEffect.StopProjection(awaiting.caseId, awaiting.plan),
        )
    }

    private fun decline(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.Decline,
    ): Transition? {
        val awaiting = state as? ProjectionRecoveryState.AwaitConfirmation ?: return null
        if (awaiting.caseId != event.caseId) return null
        return transition(ProjectionRecoveryState.Idle)
    }

    private fun projectionStopped(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ProjectionStopped,
    ): Transition? {
        val stopping = state as? ProjectionRecoveryState.StoppingProjection ?: return null
        if (stopping.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.TemporaryTest(stopping.caseId, stopping.plan),
            ProjectionRecoveryEffect.StartTemporaryTest(stopping.caseId, stopping.plan),
        )
    }

    private fun temporaryTestSucceeded(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.TemporaryTestSucceeded,
    ): Transition? {
        val testing = state as? ProjectionRecoveryState.TemporaryTest ?: return null
        if (testing.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Handoff(testing.caseId, testing.plan),
            ProjectionRecoveryEffect.RequestHandoff(testing.caseId, testing.plan),
        )
    }

    private fun handoffSucceeded(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.HandoffSucceeded,
    ): Transition? {
        val handoff = state as? ProjectionRecoveryState.Handoff ?: return null
        if (handoff.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Install(handoff.caseId, handoff.plan),
            ProjectionRecoveryEffect.Install(handoff.caseId, handoff.plan),
        )
    }

    private fun installFinished(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.InstallFinished,
    ): Transition? {
        val install = state as? ProjectionRecoveryState.Install ?: return null
        if (install.caseId != event.caseId) return null
        return when (val result = event.result) {
            ProjectionRecoveryInstallResult.Installed -> transition(
                ProjectionRecoveryState.Reconnect(install.caseId, install.plan),
                ProjectionRecoveryEffect.Reconnect(install.caseId, install.plan),
            )
            is ProjectionRecoveryInstallResult.RebootRequired -> {
                val resumablePlan = install.plan.copy(resumeToken = result.resumeToken)
                transition(
                    ProjectionRecoveryState.RebootPending(install.caseId, resumablePlan),
                    ProjectionRecoveryEffect.PersistRebootPending(
                        install.caseId,
                        resumablePlan,
                    ),
                )
            }
            is ProjectionRecoveryInstallResult.Failed ->
                failureTransition(state, install.caseId, install.plan, result.failure)
        }
    }

    private fun resumePending(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ResumePending,
    ): Transition? {
        if (state !is ProjectionRecoveryState.Idle || event.plan.resumeToken.isNullOrBlank()) {
            return null
        }
        val caseId = ProjectionRecoveryCaseId(++nextCaseId)
        return transition(
            ProjectionRecoveryState.Resume(caseId, event.plan),
            ProjectionRecoveryEffect.Resume(caseId, event.plan),
        )
    }

    private fun resumeSucceeded(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ResumeSucceeded,
    ): Transition? {
        val resume = state as? ProjectionRecoveryState.Resume ?: return null
        if (resume.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Reconnect(resume.caseId, resume.plan),
            ProjectionRecoveryEffect.Reconnect(resume.caseId, resume.plan),
        )
    }

    private fun reconnectSucceeded(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ReconnectSucceeded,
    ): Transition? {
        val reconnect = state as? ProjectionRecoveryState.Reconnect ?: return null
        if (reconnect.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Complete(reconnect.caseId, reconnect.plan),
            ProjectionRecoveryEffect.ReleaseRecoveryOwnership(reconnect.caseId),
        )
    }

    private fun actionFailed(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ActionFailed,
    ): Transition? {
        val context = state.operationContext() ?: return null
        if (context.caseId != event.caseId) return null
        return failureTransition(state, context.caseId, context.plan, event.failure)
    }

    private fun failureTransition(
        state: ProjectionRecoveryState,
        caseId: ProjectionRecoveryCaseId,
        plan: ProjectionRecoveryPlan?,
        failure: ProjectionRecoveryFailure,
    ): Transition {
        val ownsRecovery = state.stage in OWNED_STAGES
        return when {
            ownsRecovery &&
                plan != null &&
                failure.disposition ==
                ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK -> transition(
                ProjectionRecoveryState.Rollback(
                    caseId = caseId,
                    plan = plan,
                    failedStage = state.stage,
                    failure = failure,
                ),
                ProjectionRecoveryEffect.Rollback(caseId, plan),
            )
            else -> transition(
                ProjectionRecoveryState.Failed(
                    caseId = caseId,
                    plan = plan,
                    failedStage = state.stage,
                    failure = failure,
                    manualRecoveryRequired =
                        failure.disposition ==
                            ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
                ),
                *if (ownsRecovery &&
                    failure.disposition !=
                    ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED
                ) {
                    arrayOf(ProjectionRecoveryEffect.ReleaseRecoveryOwnership(caseId))
                } else {
                    emptyArray()
                },
            )
        }
    }

    private fun rollbackSucceeded(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.RollbackSucceeded,
    ): Transition? {
        val rollback = state as? ProjectionRecoveryState.Rollback ?: return null
        if (rollback.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Failed(
                caseId = rollback.caseId,
                plan = rollback.plan,
                failedStage = rollback.failedStage,
                failure = rollback.failure,
                manualRecoveryRequired = false,
            ),
            ProjectionRecoveryEffect.ReleaseRecoveryOwnership(rollback.caseId),
        )
    }

    private fun rollbackFailed(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.RollbackFailed,
    ): Transition? {
        val rollback = state as? ProjectionRecoveryState.Rollback ?: return null
        if (rollback.caseId != event.caseId) return null
        return transition(
            ProjectionRecoveryState.Failed(
                caseId = rollback.caseId,
                plan = rollback.plan,
                failedStage = ProjectionRecoveryStage.ROLLBACK,
                failure = event.failure.copy(
                    disposition =
                        ProjectionRecoveryFailureDisposition.MANUAL_RECOVERY_REQUIRED,
                ),
                manualRecoveryRequired = true,
            ),
        )
    }

    private fun manualRecoveryCompleted(
        state: ProjectionRecoveryState,
        event: ProjectionRecoveryEvent.ManualRecoveryCompleted,
    ): Transition? {
        val failed = state as? ProjectionRecoveryState.Failed ?: return null
        if (failed.caseId != event.caseId || !failed.manualRecoveryRequired) return null
        return transition(
            failed.copy(manualRecoveryRequired = false),
            ProjectionRecoveryEffect.ReleaseRecoveryOwnership(failed.caseId),
        )
    }

    private fun reset(state: ProjectionRecoveryState): Transition? = when (state) {
        is ProjectionRecoveryState.Ineligible,
        is ProjectionRecoveryState.Complete,
        is ProjectionRecoveryState.Failed,
        -> {
            val failed = state as? ProjectionRecoveryState.Failed
            if (failed?.manualRecoveryRequired == true) null
            else transition(ProjectionRecoveryState.Idle)
        }
        else -> null
    }

    private fun ProjectionRecoveryState.operationContext(): OperationContext? = when (this) {
        is ProjectionRecoveryState.StoppingProjection -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.TemporaryTest -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.Handoff -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.Install -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.RebootPending -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.Resume -> OperationContext(caseId, plan)
        is ProjectionRecoveryState.Reconnect -> OperationContext(caseId, plan)
        else -> null
    }

    private data class OperationContext(
        val caseId: ProjectionRecoveryCaseId,
        val plan: ProjectionRecoveryPlan,
    )

    private data class Transition(
        val state: ProjectionRecoveryState,
        val effects: List<ProjectionRecoveryEffect>,
    )

    private fun transition(
        state: ProjectionRecoveryState,
        vararg effects: ProjectionRecoveryEffect,
    ): Transition = Transition(state, effects.toList())

    private companion object {
        val OWNED_STAGES = setOf(
            ProjectionRecoveryStage.TEMPORARY_TEST,
            ProjectionRecoveryStage.HANDOFF,
            ProjectionRecoveryStage.INSTALL,
            ProjectionRecoveryStage.REBOOT_PENDING,
            ProjectionRecoveryStage.RESUME,
            ProjectionRecoveryStage.RECONNECT,
            ProjectionRecoveryStage.ROLLBACK,
        )
    }
}
