package com.geekplay

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.geekplay.application.ProjectionPhase
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerMaintenanceBackend
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import com.geekplay.maintenance.ProjectionControllerServiceState
import com.geekplay.ui.host.HostDaytimeRunningLightStatus
import com.geekplay.ui.host.HostMaintenanceCommand
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostSettingsSupportControllerTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext

    @Test
    @Config(sdk = [28, 29])
    fun wirelessSettingsActionsUseTheSystemEntryAndHotspotKeepsTheBackStack() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val inline = Executor(Runnable::run)
        val controller = HostSettingsSupportController(
            context = activity,
            daytimeRunningLight = DaytimeRunningLightCoordinator(null, inline, inline),
            maintenance = ProjectionControllerMaintenanceCoordinator(ReadyMaintenanceBackend, inline, inline),
            projectionPhase = { ProjectionPhase.RUNNING },
        )
        controller.use {
            it.submitMaintenance(
                HostMaintenanceCommand.OpenWifiSettings,
                onRestoreRequested = {},
                onExitRequested = {},
                onExternalActivityFailure = { error -> throw error },
            )
            val expected = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            val started = shadowOf(activity).nextStartedActivity
                ?: shadowOf(activity.application).nextStartedActivity
            assertEquals(expected, started.action)

            it.submitMaintenance(
                HostMaintenanceCommand.OpenHotspotSettings,
                onRestoreRequested = {},
                onExitRequested = {},
                onExternalActivityFailure = { error -> throw error },
            )
            val hotspotSettings = shadowOf(activity).nextStartedActivity
            assertEquals(Settings.ACTION_WIRELESS_SETTINGS, hotspotSettings.action)
            assertEquals(0, hotspotSettings.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    @Test
    fun mapsProductSupportOwnersIntoOneSettingsSnapshot() {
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
        assertTrue(initial.projectionControllerMaintenance.supported)

        assertTrue(controller.inspectProjectionController())
        val resolved = controller.uiState()

        assertTrue(changes >= 3)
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
            maintenance = maintenance,
            projectionPhase = { ProjectionPhase.IDLE },
        )
        var changes = 0
        controller.observe { changes += 1 }
        controller.close()

        maintenance.inspect()

        assertEquals(1, changes)
    }

    @Test
    fun sharedMaintenanceCommandsUseOneProductOwnerAndProtocolCallbacks() {
        val backend = RecordingMaintenanceBackend()
        val controller = HostSettingsSupportController(
            context = context,
            daytimeRunningLight = DaytimeRunningLightCoordinator(
                controller = null,
                workerExecutor = Executor(Runnable::run),
                callbackExecutor = Executor(Runnable::run),
            ),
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

        submit(HostMaintenanceCommand.RefreshProjectionControllerMaintenance)
        submit(HostMaintenanceCommand.RestoreOriginalProjectionController)
        submit(HostMaintenanceCommand.ExitApplication)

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
            operationPending = false,
            canRestoreOriginal = true,
        )
    }
}
