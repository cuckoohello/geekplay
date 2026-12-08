package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerInspectionResult
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot
import com.geekplay.recovery.ProjectionControllerRepairResult
import com.geekplay.recovery.ProjectionControllerRestoreResult
import com.geekplay.recovery.ProjectionControllerServiceState
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionControllerMaintenanceCoordinatorTest {
    @Test
    fun serializesInspectionAndPublishesVerifiedSnapshot() {
        val worker = ManualExecutor()
        val backend = FakeBackend()
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        val states = mutableListOf<ProjectionControllerMaintenanceState>()
        coordinator.observe(states::add)

        assertTrue(coordinator.inspect())
        assertFalse(coordinator.inspect())
        assertTrue(states.last().loading)
        worker.runNext()

        assertFalse(states.last().loading)
        assertEquals(snapshot(), states.last().snapshot)
        assertEquals(listOf("inspect"), backend.calls)
    }

    @Test
    fun restoreFailureExposesOnlyStableFailureCode() {
        val worker = ManualExecutor()
        val backend = FakeBackend(restoreFails = true)
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        var latest = ProjectionControllerMaintenanceState()
        coordinator.observe { latest = it }

        assertTrue(coordinator.restoreOriginal())
        worker.runNext()

        assertEquals("restore-rejected", latest.failureType)
        assertEquals(null, latest.snapshot)
    }

    @Test
    fun unavailableBackendNeverStartsAnOperation() {
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = null,
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )

        assertFalse(coordinator.inspect())
        assertFalse(coordinator.restoreOriginal())
    }

    @Test
    fun guardedRestoreRequiresAnIdleProjectionAndVerifiedBackup() {
        val worker = ManualExecutor()
        val backend = FakeBackend()
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )

        assertFalse(coordinator.restoreOriginalIfAllowed(ProjectionPhase.IDLE))
        assertTrue(coordinator.inspect())
        worker.runNext()
        assertFalse(coordinator.restoreOriginalIfAllowed(ProjectionPhase.RUNNING))
        assertTrue(coordinator.restoreOriginalIfAllowed(ProjectionPhase.IDLE))
        worker.runNext()

        assertEquals(listOf("inspect", "restore"), backend.calls)
    }

    @Test
    fun guardedRepairRequiresIdleProjectionAndAnInspectedCandidate() {
        val worker = ManualExecutor()
        val backend = FakeBackend()
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        val method = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("wireless"),
        )

        assertFalse(coordinator.repairIfAllowed(ProjectionPhase.IDLE, method))
        assertTrue(coordinator.inspect())
        worker.runNext()
        assertFalse(coordinator.repairIfAllowed(ProjectionPhase.RUNNING, method))
        assertTrue(coordinator.repairIfAllowed(ProjectionPhase.IDLE, method))
        worker.runNext()

        assertEquals(listOf("inspect", "repair"), backend.calls)
    }

    @Test
    fun aFailedRepairKeepsTheMilestoneItStoppedAt() {
        val worker = ManualExecutor()
        val backend = FakeBackend(repairFails = true)
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        var latest = ProjectionControllerMaintenanceState()
        coordinator.observe { latest = it }
        val method = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("wireless"),
        )

        assertTrue(coordinator.repair(method))
        worker.runNext()

        assertEquals("install-failed", latest.failureType)
        assertEquals("installed-spp-listener-timeout", latest.failureDetail)
        assertEquals(
            com.geekplay.recovery.ProjectionControllerRepairStage.STOPPING_SERVICE,
            latest.progressStage,
        )
    }

    private class FakeBackend(
        private val restoreFails: Boolean = false,
        private val repairFails: Boolean = false,
    ) : ProjectionControllerMaintenanceBackend {
        override val backendId = "test"
        val calls = mutableListOf<String>()

        override fun inspectController(): ProjectionControllerInspectionResult {
            calls += "inspect"
            return ProjectionControllerInspectionResult.Ready(snapshot())
        }

        override fun repairController(
            sourceMethod: ConnectionMethodKey,
            onProgress: (com.geekplay.recovery.ProjectionControllerRepairStage) -> Unit,
        ): ProjectionControllerRepairResult {
            calls += "repair"
            onProgress(com.geekplay.recovery.ProjectionControllerRepairStage.PREPARING)
            onProgress(com.geekplay.recovery.ProjectionControllerRepairStage.STOPPING_SERVICE)
            if (repairFails) {
                return ProjectionControllerRepairResult.Failed(
                    com.geekplay.recovery.ProjectionControllerMaintenanceFailure(
                        code = "install-failed",
                        detail = "installed-spp-listener-timeout",
                    ),
                )
            }
            return ProjectionControllerRepairResult.Repaired(snapshot())
        }

        override fun restoreOriginalController(): ProjectionControllerRestoreResult {
            calls += "restore"
            return if (restoreFails) {
                ProjectionControllerRestoreResult.Failed(
                    com.geekplay.recovery.ProjectionControllerMaintenanceFailure(
                        code = "restore-rejected",
                        detail = "sensitive implementation detail",
                    ),
                )
            } else {
                ProjectionControllerRestoreResult.Restored(snapshot())
            }
        }
    }

    private class ManualExecutor : Executor {
        private val work = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            work += command
        }
        fun runNext() = work.removeFirst().run()
    }

    private companion object {
        fun snapshot() = ProjectionControllerMaintenanceSnapshot(
            backendId = "test",
            rootAvailable = true,
            systemMountReadOnly = true,
            serviceState = ProjectionControllerServiceState.RUNNING,
            transportListenerAvailable = true,
            firmwareKind = ProjectionControllerFirmwareKind.MANAGED,
            backupKind = ProjectionControllerFirmwareKind.ORIGINAL,
            systemSha256 = "a".repeat(64),
            backupSha256 = "b".repeat(64),
            candidateSha256 = "c".repeat(64),
            recoveryOperationPending = false,
            canRestoreOriginal = true,
        )
    }
}
