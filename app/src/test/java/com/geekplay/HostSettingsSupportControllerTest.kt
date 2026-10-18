package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerInspectionResult
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot
import com.geekplay.recovery.ProjectionControllerRestoreResult
import com.geekplay.recovery.ProjectionControllerServiceState
import com.geekplay.ui.host.HostDaytimeRunningLightStatus
import com.geekplay.ui.host.HostMaintenanceCommand
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import com.geekplay.vehicle.diagnostics.HeadUnitServiceState
import com.geekplay.vehicle.diagnostics.HeadUnitSocketObservation
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostSettingsSupportControllerTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext

    @Test
    fun mapsProductSupportOwnersIntoOneSettingsSnapshot() {
        val diagnostics = HeadUnitDiagnosticsCoordinator(
            provider = HeadUnitDiagnosticsProvider { diagnosticsSnapshot() },
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )
        val maintenance = ProjectionControllerMaintenanceCoordinator(
            backend = ReadyMaintenanceBackend,
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )
        val controller = HostSettingsSupportController(
            context = context,
            daytimeRunningLight = DaytimeRunningLightCoordinator(
                controller = null,
                workerExecutor = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            diagnostics = diagnostics,
            maintenance = maintenance,
            projectionPhase = { ProjectionPhase.IDLE },
        )
        var changes = 0
        val observation = controller.observe { changes += 1 }

        val initial = controller.uiState()
        assertEquals(
            HostDaytimeRunningLightStatus.UNAVAILABLE,
            initial.daytimeRunningLight.status,
        )
        assertTrue(initial.headUnitDiagnostics.supported)
        assertTrue(initial.projectionControllerMaintenance.supported)

        assertTrue(controller.refreshHeadUnitDiagnostics())
        assertTrue(controller.inspectProjectionController())
        val resolved = controller.uiState()

        assertTrue(changes >= 3)
        assertTrue(resolved.headUnitDiagnostics.rows.isNotEmpty())
        assertTrue(resolved.projectionControllerMaintenance.rows.isNotEmpty())
        assertTrue(resolved.projectionControllerMaintenance.canRestoreOriginal)
        observation.close()
        controller.close()
    }

    @Test
    fun restoreEligibilityTracksCurrentProjectionPhaseAndRevalidatesCommand() {
        var phase = ProjectionPhase.IDLE
        val backend = RecordingMaintenanceBackend()
        val maintenance = ProjectionControllerMaintenanceCoordinator(
            backend = backend,
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )
        val controller = HostSettingsSupportController(
            context = context,
            daytimeRunningLight = DaytimeRunningLightCoordinator(
                controller = null,
                workerExecutor = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            diagnostics = HeadUnitDiagnosticsCoordinator(
                provider = null,
                worker = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            maintenance = maintenance,
            projectionPhase = { phase },
        )

        assertTrue(controller.inspectProjectionController())
        assertTrue(controller.canRestoreOriginalProjectionController())
        phase = ProjectionPhase.RUNNING
        assertFalse(controller.canRestoreOriginalProjectionController())
        assertFalse(controller.restoreOriginalProjectionController())
        phase = ProjectionPhase.IDLE
        assertTrue(controller.restoreOriginalProjectionController())

        assertEquals(listOf("inspect", "restore"), backend.calls)
        controller.close()
    }

    @Test
    fun closeStopsProductSupportNotificationsForTheUnmountedHost() {
        val diagnostics = HeadUnitDiagnosticsCoordinator(
            provider = HeadUnitDiagnosticsProvider { diagnosticsSnapshot() },
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )
        val controller = HostSettingsSupportController(
            context = context,
            daytimeRunningLight = DaytimeRunningLightCoordinator(
                controller = null,
                workerExecutor = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            diagnostics = diagnostics,
            maintenance = ProjectionControllerMaintenanceCoordinator(
                backend = null,
                worker = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            projectionPhase = { ProjectionPhase.IDLE },
        )
        var changes = 0
        controller.observe { changes += 1 }
        controller.close()

        diagnostics.refresh()

        assertEquals(1, changes)
    }

    @Test
    fun sharedMaintenanceCommandsUseOneProductOwnerAndProtocolCallbacks() {
        val backend = RecordingMaintenanceBackend()
        val diagnostics = HeadUnitDiagnosticsCoordinator(
            provider = HeadUnitDiagnosticsProvider { diagnosticsSnapshot() },
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )
        val controller = HostSettingsSupportController(
            context = context,
            daytimeRunningLight = DaytimeRunningLightCoordinator(
                controller = null,
                workerExecutor = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            diagnostics = diagnostics,
            maintenance = ProjectionControllerMaintenanceCoordinator(
                backend = backend,
                worker = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
            projectionPhase = { ProjectionPhase.IDLE },
        )
        var restoreRequests = 0
        var exitRequests = 0
        val submit: (HostMaintenanceCommand) -> Unit = { command ->
            controller.submitMaintenance(
                command = command,
                onRestoreRequested = { restoreRequests += 1 },
                onExitRequested = { exitRequests += 1 },
                onExternalActivityFailure = {},
            )
        }

        submit(HostMaintenanceCommand.RefreshHeadUnitDiagnostics)
        submit(HostMaintenanceCommand.RefreshProjectionControllerMaintenance)
        submit(HostMaintenanceCommand.RestoreOriginalProjectionController)
        submit(HostMaintenanceCommand.ExitApplication)

        assertTrue(controller.uiState().headUnitDiagnostics.rows.isNotEmpty())
        assertEquals(listOf("inspect"), backend.calls)
        assertEquals(1, restoreRequests)
        assertEquals(1, exitRequests)
        controller.close()
    }

    private object ReadyMaintenanceBackend : ProjectionControllerMaintenanceBackend {
        override val backendId = "test"

        override fun inspectController(): ProjectionControllerInspectionResult =
            ProjectionControllerInspectionResult.Ready(maintenanceSnapshot())

        override fun restoreOriginalController(): ProjectionControllerRestoreResult =
            ProjectionControllerRestoreResult.Restored(maintenanceSnapshot())
    }

    private class RecordingMaintenanceBackend : ProjectionControllerMaintenanceBackend {
        override val backendId = "test"
        val calls = mutableListOf<String>()

        override fun inspectController(): ProjectionControllerInspectionResult {
            calls += "inspect"
            return ProjectionControllerInspectionResult.Ready(maintenanceSnapshot())
        }

        override fun restoreOriginalController(): ProjectionControllerRestoreResult {
            calls += "restore"
            return ProjectionControllerRestoreResult.Restored(maintenanceSnapshot())
        }
    }

    private companion object {
        fun diagnosticsSnapshot() = HeadUnitDiagnosticsSnapshot(
            projectionControllerService = HeadUnitServiceState.RUNNING,
            secondaryBluetoothService = HeadUnitServiceState.STOPPED,
            bluetoothStack = "test",
            projectionControllerSocket = HeadUnitSocketObservation(
                present = true,
                listening = true,
            ),
        )

        fun maintenanceSnapshot() = ProjectionControllerMaintenanceSnapshot(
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
