package com.geekplay

import android.content.Context
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionProblem
import com.geekplay.projection.ProjectionProblemCategory
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.RequiredUserAction
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerMaintenanceBackend
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRepairResult
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import com.geekplay.maintenance.ProjectionControllerServiceState
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProtocolControllerRepairControllerTest {
    private val context: Context = RuntimeEnvironment.getApplication().applicationContext
    private val worker = ManualExecutor()
    private val backend = FakeBackend()
    private val maintenance = ProjectionControllerMaintenanceCoordinator(
        backend = backend,
        worker = worker,
        callbackExecutor = Executor(Runnable::run),
    )
    private val events = mutableListOf<String>()
    private var problem = ProjectionProblem(
        ProtocolId("carplay"),
        ProjectionProblemCategory.PROTOCOL,
        "protocol.iap2-ready",
        RequiredUserAction.RETRY,
        retryable = true,
    )
    private val controller = ProtocolControllerRepairController(
        context = context,
        maintenance = maintenance,
        runOnUiThread = { task -> task() },
        render = { events += "render" },
        log = { message -> events += "log:$message" },
        currentProblem = { problem },
        onRepairOffered = { events += "offered" },
        onRepairing = { events += "repairing" },
        onRepairFailed = { message -> events += "failed:$message" },
        retryConnection = {
            events += "retry"
            true
        },
    )

    @Test
    fun eligibleFailureInspectsTheControllerAndOffersRepair() {
        controller.observe()

        controller.onProtocolFailure(eligible = true, expectedProblem = problem)
        worker.runNext()

        assertTrue("offered" in events)
        assertTrue(backend.calls == listOf("inspect"))
    }

    @Test
    fun aLateInspectionCannotAnnotateANewerFailure() {
        controller.observe()
        controller.onProtocolFailure(eligible = true, expectedProblem = problem)
        problem = problem.copy(diagnosticCode = "protocol.other")

        worker.runNext()

        assertFalse("offered" in events)
    }

    @Test
    fun repairPublishesTheLadderAndRetriesAfterSuccess() {
        controller.observe()
        controller.onProtocolFailure(eligible = true, expectedProblem = problem)
        worker.runNext()

        assertTrue(
            controller.requestRepair(
                projectionPhase = { ProjectionPhase.IDLE },
                sourceMethod = ConnectionMethodKey(
                    ProtocolId("carplay"),
                    ConnectionMethodId("wireless"),
                ),
                stopProjection = { onStopped -> onStopped() },
            ),
        )
        worker.runNext()

        assertTrue("repairing" in events)
        assertTrue("retry" in events)
        assertFalse(events.any { it.startsWith("failed:") })
    }

    @Test
    fun anActiveProjectionIsStoppedBeforeTheRepairStarts() {
        controller.observe()
        controller.onProtocolFailure(eligible = true, expectedProblem = problem)
        worker.runNext()
        var phase = ProjectionPhase.RUNNING
        var stopRequested = false

        assertTrue(
            controller.requestRepair(
                projectionPhase = { phase },
                sourceMethod = ConnectionMethodKey(
                    ProtocolId("carplay"),
                    ConnectionMethodId("wireless"),
                ),
                stopProjection = { onStopped ->
                    stopRequested = true
                    phase = ProjectionPhase.IDLE
                    onStopped()
                },
            ),
        )
        worker.runNext()

        assertTrue(stopRequested)
        assertTrue("repairing" in events)
        assertTrue("retry" in events)
        assertFalse(events.any { it.startsWith("failed:") })
    }

    @Test
    fun aRepairFailsVisiblyWhenProjectionCannotBecomeIdle() {
        controller.observe()
        controller.onProtocolFailure(eligible = true, expectedProblem = problem)
        worker.runNext()

        assertTrue(
            controller.requestRepair(
                projectionPhase = { ProjectionPhase.RUNNING },
                sourceMethod = ConnectionMethodKey(
                    ProtocolId("carplay"),
                    ConnectionMethodId("wireless"),
                ),
                stopProjection = { onStopped -> onStopped() },
            ),
        )

        assertTrue(events.any { it.startsWith("failed:projection-stop-incomplete") })
    }

    private class FakeBackend : ProjectionControllerMaintenanceBackend {
        override val backendId = "test"
        val calls = mutableListOf<String>()

        override fun inspectController(): ProjectionControllerInspectionResult {
            calls += "inspect"
            return ProjectionControllerInspectionResult.Ready(
                snapshot(ProjectionControllerFirmwareKind.ORIGINAL),
            )
        }

        override fun repairController(
            sourceMethod: ConnectionMethodKey,
            onProgress: (ProjectionControllerRepairStage) -> Unit,
        ): ProjectionControllerRepairResult {
            calls += "repair"
            onProgress(ProjectionControllerRepairStage.PREPARING)
            onProgress(ProjectionControllerRepairStage.STOPPING_SERVICE)
            return ProjectionControllerRepairResult.Repaired(
                snapshot(ProjectionControllerFirmwareKind.MANAGED),
            )
        }

        override fun restoreOriginalController(): ProjectionControllerRestoreResult =
            error("unused")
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
            firmwareKind: ProjectionControllerFirmwareKind,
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
            operationPending = false,
            canRestoreOriginal = false,
        )
    }
}
