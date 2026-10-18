package com.geekplay.recovery

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProjectionControllerFailure
import com.geekplay.projection.ProjectionControllerFailurePoint
import com.geekplay.projection.ProjectionRuntimeBackendId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionRecoveryMachineTest {
    @Test
    fun confirmationIsTheFirstDestructiveEffect() {
        val machine = ProjectionRecoveryMachine()
        val trigger = trigger()

        val classify = machine.dispatch(ProjectionRecoveryEvent.ObserveFailure(trigger))
        val caseId = (machine.state as ProjectionRecoveryState.Classifying).caseId
        val preflight = machine.dispatch(
            ProjectionRecoveryEvent.Classified(
                caseId,
                ProjectionRecoveryEligibility.Eligible,
            ),
        )
        val awaiting = machine.dispatch(
            ProjectionRecoveryEvent.PreflightFinished(
                caseId,
                ProjectionRecoveryPreflightResult.Ready(plan()),
            ),
        )

        assertEquals(
            listOf(ProjectionRecoveryEffect.Classify(caseId, trigger)),
            classify,
        )
        assertEquals(
            listOf(ProjectionRecoveryEffect.RunPreflight(caseId, trigger)),
            preflight,
        )
        assertTrue(awaiting.isEmpty())
        assertTrue(machine.state is ProjectionRecoveryState.AwaitConfirmation)
        assertEquals(
            trigger.failure.connectionMethod,
            (machine.state as ProjectionRecoveryState.AwaitConfirmation).plan.sourceMethod,
        )

        val effects = machine.dispatch(ProjectionRecoveryEvent.Confirm(caseId))

        assertEquals(
            listOf(ProjectionRecoveryEffect.StopProjection(caseId, plan())),
            effects,
        )
        assertTrue(machine.state is ProjectionRecoveryState.StoppingProjection)
    }

    @Test
    fun decliningBeforeConfirmationReturnsToIdleWithoutSideEffects() {
        val machine = awaitingConfirmationMachine()
        val caseId = machine.state.caseId()

        val effects = machine.dispatch(ProjectionRecoveryEvent.Decline(caseId))

        assertTrue(effects.isEmpty())
        assertEquals(ProjectionRecoveryState.Idle, machine.state)
    }

    @Test
    fun fullInstallFlowRunsInStrictOrderAndReleasesOwnershipAfterReconnect() {
        val machine = awaitingConfirmationMachine()
        val caseId = machine.state.caseId()

        assertEffect<ProjectionRecoveryEffect.StopProjection>(
            machine.dispatch(ProjectionRecoveryEvent.Confirm(caseId)),
        )
        assertEffect<ProjectionRecoveryEffect.StartTemporaryTest>(
            machine.dispatch(ProjectionRecoveryEvent.ProjectionStopped(caseId)),
        )
        assertEffect<ProjectionRecoveryEffect.RequestHandoff>(
            machine.dispatch(ProjectionRecoveryEvent.TemporaryTestSucceeded(caseId)),
        )
        assertEffect<ProjectionRecoveryEffect.Install>(
            machine.dispatch(ProjectionRecoveryEvent.HandoffSucceeded(caseId)),
        )
        assertEffect<ProjectionRecoveryEffect.Reconnect>(
            machine.dispatch(
                ProjectionRecoveryEvent.InstallFinished(
                    caseId,
                    ProjectionRecoveryInstallResult.Installed,
                ),
            ),
        )
        assertEffect<ProjectionRecoveryEffect.ReleaseRecoveryOwnership>(
            machine.dispatch(ProjectionRecoveryEvent.ReconnectSucceeded(caseId)),
        )
        assertTrue(machine.state is ProjectionRecoveryState.Complete)
    }

    @Test
    fun rebootOutcomePersistsResumeBeforeAnyReconnect() {
        val machine = installMachine()
        val caseId = machine.state.caseId()

        val effects = machine.dispatch(
            ProjectionRecoveryEvent.InstallFinished(
                caseId,
                ProjectionRecoveryInstallResult.RebootRequired("resume-1"),
            ),
        )

        val state = machine.state as ProjectionRecoveryState.RebootPending
        assertEquals("resume-1", state.plan.resumeToken)
        assertEffect<ProjectionRecoveryEffect.PersistRebootPending>(effects)
        assertFalse(effects.any { it is ProjectionRecoveryEffect.Reconnect })

        val resumed = ProjectionRecoveryMachine()
        val resumeEffects = resumed.dispatch(
            ProjectionRecoveryEvent.ResumePending(state.plan),
        )
        val resumeCaseId = resumed.state.caseId()
        assertEffect<ProjectionRecoveryEffect.Resume>(resumeEffects)
        assertEffect<ProjectionRecoveryEffect.Reconnect>(
            resumed.dispatch(ProjectionRecoveryEvent.ResumeSucceeded(resumeCaseId)),
        )
    }

    @Test
    fun recoverableFailureRollsBackBeforeReleasingOwnership() {
        val machine = temporaryTestMachine()
        val caseId = machine.state.caseId()
        val originalFailure = recoveryFailure(
            ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK,
        )

        val rollback = machine.dispatch(
            ProjectionRecoveryEvent.ActionFailed(caseId, originalFailure),
        )

        assertEffect<ProjectionRecoveryEffect.Rollback>(rollback)
        assertFalse(rollback.any { it is ProjectionRecoveryEffect.ReleaseRecoveryOwnership })
        val released = machine.dispatch(ProjectionRecoveryEvent.RollbackSucceeded(caseId))
        val failed = machine.state as ProjectionRecoveryState.Failed
        assertEquals(originalFailure, failed.failure)
        assertFalse(failed.manualRecoveryRequired)
        assertEffect<ProjectionRecoveryEffect.ReleaseRecoveryOwnership>(released)
    }

    @Test
    fun rollbackFailureKeepsOwnershipUntilManualRecoveryCompletes() {
        val machine = temporaryTestMachine()
        val caseId = machine.state.caseId()
        machine.dispatch(
            ProjectionRecoveryEvent.ActionFailed(
                caseId,
                recoveryFailure(ProjectionRecoveryFailureDisposition.AUTOMATIC_ROLLBACK),
            ),
        )

        val effects = machine.dispatch(
            ProjectionRecoveryEvent.RollbackFailed(
                caseId,
                recoveryFailure(ProjectionRecoveryFailureDisposition.NO_ROLLBACK),
            ),
        )

        val failed = machine.state as ProjectionRecoveryState.Failed
        assertTrue(failed.manualRecoveryRequired)
        assertTrue(effects.isEmpty())
        assertTrue(machine.dispatch(ProjectionRecoveryEvent.Reset).isEmpty())
        assertTrue(machine.state is ProjectionRecoveryState.Failed)

        assertEffect<ProjectionRecoveryEffect.ReleaseRecoveryOwnership>(
            machine.dispatch(ProjectionRecoveryEvent.ManualRecoveryCompleted(caseId)),
        )
    }

    @Test
    fun staleCompletionCannotAdvanceANewerCase() {
        val machine = ProjectionRecoveryMachine()
        machine.dispatch(ProjectionRecoveryEvent.ObserveFailure(trigger()))
        val firstCase = machine.state.caseId()
        machine.dispatch(
            ProjectionRecoveryEvent.Classified(
                firstCase,
                ProjectionRecoveryEligibility.Ineligible(
                    ProjectionRecoveryIneligibility.PLATFORM_UNSUPPORTED,
                ),
            ),
        )
        machine.dispatch(ProjectionRecoveryEvent.Reset)
        machine.dispatch(ProjectionRecoveryEvent.ObserveFailure(trigger()))
        val secondCase = machine.state.caseId()

        val effects = machine.dispatch(
            ProjectionRecoveryEvent.PreflightFinished(
                firstCase,
                ProjectionRecoveryPreflightResult.Ready(plan()),
            ),
        )

        assertTrue(effects.isEmpty())
        assertEquals(secondCase, machine.state.caseId())
        assertTrue(machine.state is ProjectionRecoveryState.Classifying)
    }

    private fun awaitingConfirmationMachine(): ProjectionRecoveryMachine =
        ProjectionRecoveryMachine().also { machine ->
            machine.dispatch(ProjectionRecoveryEvent.ObserveFailure(trigger()))
            val caseId = machine.state.caseId()
            machine.dispatch(
                ProjectionRecoveryEvent.Classified(
                    caseId,
                    ProjectionRecoveryEligibility.Eligible,
                ),
            )
            machine.dispatch(
                ProjectionRecoveryEvent.PreflightFinished(
                    caseId,
                    ProjectionRecoveryPreflightResult.Ready(plan()),
                ),
            )
        }

    private fun temporaryTestMachine(): ProjectionRecoveryMachine =
        awaitingConfirmationMachine().also { machine ->
            val caseId = machine.state.caseId()
            machine.dispatch(ProjectionRecoveryEvent.Confirm(caseId))
            machine.dispatch(ProjectionRecoveryEvent.ProjectionStopped(caseId))
        }

    private fun installMachine(): ProjectionRecoveryMachine =
        temporaryTestMachine().also { machine ->
            val caseId = machine.state.caseId()
            machine.dispatch(ProjectionRecoveryEvent.TemporaryTestSucceeded(caseId))
            machine.dispatch(ProjectionRecoveryEvent.HandoffSucceeded(caseId))
        }

    private fun trigger(): ProjectionRecoveryTrigger =
        ProjectionRecoveryTrigger(
            failure(
                protocol = ProtocolId("carplay"),
                point = ProjectionControllerFailurePoint.TRANSPORT_CONNECT,
                backend = ProjectionRuntimeBackendId("platform-spp"),
            ),
        )

    private fun failure(
        protocol: ProtocolId,
        point: ProjectionControllerFailurePoint,
        backend: ProjectionRuntimeBackendId,
    ): ProjectionControllerFailure =
        ProjectionControllerFailure(
            connectionMethod = ConnectionMethodKey(
                protocol,
                ConnectionMethodId("test"),
            ),
            point = point,
            runtimeBackendId = backend,
            code = "typed-code",
        )

    private fun plan(): ProjectionRecoveryPlan =
        ProjectionRecoveryPlan(
            operationId = "operation-1",
            backendId = "test-backend",
            candidateSha256 = "a".repeat(64),
            target = ProjectionRecoveryTarget("AA:BB:CC:DD:EE:01", "Driver"),
            sourceMethod = ConnectionMethodKey(
                ProtocolId("carplay"),
                ConnectionMethodId("test"),
            ),
        )

    private fun recoveryFailure(
        disposition: ProjectionRecoveryFailureDisposition,
    ): ProjectionRecoveryFailure =
        ProjectionRecoveryFailure(
            code = "test-failure",
            detail = "failure detail",
            disposition = disposition,
        )

    private fun ProjectionRecoveryState.caseId(): ProjectionRecoveryCaseId = when (this) {
        is ProjectionRecoveryState.Classifying -> caseId
        is ProjectionRecoveryState.Ineligible -> caseId
        is ProjectionRecoveryState.Preflight -> caseId
        is ProjectionRecoveryState.AwaitConfirmation -> caseId
        is ProjectionRecoveryState.StoppingProjection -> caseId
        is ProjectionRecoveryState.TemporaryTest -> caseId
        is ProjectionRecoveryState.Handoff -> caseId
        is ProjectionRecoveryState.Install -> caseId
        is ProjectionRecoveryState.RebootPending -> caseId
        is ProjectionRecoveryState.Resume -> caseId
        is ProjectionRecoveryState.Reconnect -> caseId
        is ProjectionRecoveryState.Rollback -> caseId
        is ProjectionRecoveryState.Complete -> caseId
        is ProjectionRecoveryState.Failed -> caseId
        ProjectionRecoveryState.Idle -> error("Idle has no caseId")
    }

    private inline fun <reified Effect : ProjectionRecoveryEffect> assertEffect(
        effects: List<ProjectionRecoveryEffect>,
    ) {
        assertTrue(
            "Expected ${Effect::class.java.simpleName}, got $effects",
            effects.singleOrNull() is Effect,
        )
    }
}
