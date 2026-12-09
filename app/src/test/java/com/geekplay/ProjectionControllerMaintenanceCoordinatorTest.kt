package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerMaintenanceBackend
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRepairResult
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import com.geekplay.maintenance.ProjectionControllerServiceState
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
    fun restoreStaysAvailableWhileAnOperationIsPending() {
        val worker = ManualExecutor()
        val backend = FakeBackend(pendingOperation = true)
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )

        assertTrue(coordinator.inspect())
        worker.runNext()

        assertTrue(coordinator.restoreOriginalIfAllowed(ProjectionPhase.IDLE))
        worker.runNext()

        assertEquals(listOf("inspect", "restore"), backend.calls)
    }

    @Test
    fun directReplacementUsesTheBackendOperationWithoutAPhoneMethod() {
        val worker = ManualExecutor()
        val backend = FakeBackend(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL)
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )

        assertTrue(coordinator.inspect())
        worker.runNext()
        assertTrue(coordinator.replaceDirectlyIfAllowed(ProjectionPhase.IDLE))
        worker.runNext()

        assertEquals(listOf("inspect", "replace-direct"), backend.calls)
    }

    @Test
    fun guardedRepairRequiresIdleProjectionAndAnInspectedCandidate() {
        val worker = ManualExecutor()
        val backend = FakeBackend(
            firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL,
        )
        val coordinator = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        val method = ConnectionMethodKey(
            ProtocolId("carplay"),
            ConnectionMethodId("wireless"),
        )

        assertFalse(coordinator.canRepairProjectionController(ProjectionPhase.IDLE))
        assertTrue(coordinator.inspect())
        worker.runNext()
        assertFalse(coordinator.canRepairProjectionController(ProjectionPhase.RUNNING))
        assertTrue(coordinator.canRepairProjectionController(ProjectionPhase.IDLE))
        assertTrue(coordinator.repair(method))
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
            com.geekplay.maintenance.ProjectionControllerRepairStage.STOPPING_SERVICE,
            latest.progressStage,
        )
    }

    private class FakeBackend(
        private val restoreFails: Boolean = false,
        private val repairFails: Boolean = false,
        private val firmwareKind: ProjectionControllerFirmwareKind =
            ProjectionControllerFirmwareKind.MANAGED,
        private val pendingOperation: Boolean = false,
    ) : ProjectionControllerMaintenanceBackend {
        override val backendId = "test"
        val calls = mutableListOf<String>()

        override fun inspectController(): ProjectionControllerInspectionResult {
            calls += "inspect"
            return ProjectionControllerInspectionResult.Ready(
                snapshot(firmwareKind, pendingOperation),
            )
        }

        override fun repairController(
            sourceMethod: ConnectionMethodKey,
            onProgress: (com.geekplay.maintenance.ProjectionControllerRepairStage) -> Unit,
        ): ProjectionControllerRepairResult {
            calls += "repair"
            onProgress(com.geekplay.maintenance.ProjectionControllerRepairStage.PREPARING)
            onProgress(com.geekplay.maintenance.ProjectionControllerRepairStage.STOPPING_SERVICE)
            if (repairFails) {
                return ProjectionControllerRepairResult.Failed(
                    com.geekplay.maintenance.ProjectionControllerMaintenanceFailure(
                        code = "install-failed",
                        detail = "installed-spp-listener-timeout",
                    ),
                )
            }
            return ProjectionControllerRepairResult.Repaired(
                snapshot(firmwareKind, pendingOperation),
            )
        }

        override fun replaceControllerDirectly(
            onProgress: (com.geekplay.maintenance.ProjectionControllerRepairStage) -> Unit,
        ): ProjectionControllerRepairResult {
            calls += "replace-direct"
            onProgress(com.geekplay.maintenance.ProjectionControllerRepairStage.PREPARING)
            return ProjectionControllerRepairResult.Repaired(
                snapshot(ProjectionControllerFirmwareKind.MANAGED, pendingOperation),
            )
        }

        override fun restoreOriginalController(): ProjectionControllerRestoreResult {
            calls += "restore"
            return if (restoreFails) {
                ProjectionControllerRestoreResult.Failed(
                    com.geekplay.maintenance.ProjectionControllerMaintenanceFailure(
                        code = "restore-rejected",
                        detail = "sensitive implementation detail",
                    ),
                )
            } else {
                ProjectionControllerRestoreResult.Restored(
                    snapshot(firmwareKind, pendingOperation),
                )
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
        fun snapshot(
            firmwareKind: ProjectionControllerFirmwareKind =
                ProjectionControllerFirmwareKind.MANAGED,
            pendingOperation: Boolean = false,
        ) = ProjectionControllerMaintenanceSnapshot(
            backendId = "test",
            rootAvailable = true,
            systemMountReadOnly = true,
            serviceState = ProjectionControllerServiceState.RUNNING,
            transportListenerAvailable = true,
            firmwareKind = firmwareKind,
            backupKind = ProjectionControllerFirmwareKind.ORIGINAL,
            systemSha256 = "a".repeat(64),
            backupSha256 = "b".repeat(64),
            candidateSha256 = "c".repeat(64),
            operationPending = pendingOperation,
            canRestoreOriginal = true,
        )
    }
}
