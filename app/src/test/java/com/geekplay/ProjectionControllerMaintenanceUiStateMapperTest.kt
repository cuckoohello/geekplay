package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.maintenance.ProjectionControllerServiceState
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
class ProjectionControllerMaintenanceUiStateMapperTest {
    private val context = RuntimeEnvironment.getApplication().applicationContext

    @Test
    fun exposesSemanticStateWithoutHashesAndAllowsIdleRestore() {
        val snapshot = snapshot(
            canRestore = true,
            firmwareKind = ProjectionControllerFirmwareKind.REPLACED,
        )
        val state = ProjectionControllerMaintenanceUiStateMapper.map(
            context = context,
            supported = true,
            projectionPhase = ProjectionPhase.IDLE,
            loading = false,
            failure = null,
            snapshot = snapshot,
        )
        val rendered = state.rows.joinToString { "${it.label}:${it.value}" }

        assertTrue(state.canRestoreOriginal)
        assertTrue(state.canRepair)
        assertFalse(rendered.contains(snapshot.systemSha256!!))
        assertFalse(rendered.contains(snapshot.backupSha256!!))
        assertFalse(rendered.contains(snapshot.backendId))
    }

    @Test
    fun activeProjectionAlwaysDisablesRestore() {
        val state = ProjectionControllerMaintenanceUiStateMapper.map(
            context = context,
            supported = true,
            projectionPhase = ProjectionPhase.RUNNING,
            loading = false,
            failure = null,
            snapshot = snapshot(canRestore = true),
        )

        assertFalse(state.canRestoreOriginal)
        assertFalse(state.canRepair)
        assertTrue(
            state.status.contains(
                context.getString(R.string.projection_controller_maintenance_stop_projection),
            ),
        )
    }

    @Test
    fun settingsShowsARepairingStatusWithoutTheHomeLadder() {
        val running = ProjectionControllerMaintenanceUiStateMapper.map(
            context = context,
            supported = true,
            projectionPhase = ProjectionPhase.IDLE,
            loading = true,
            failure = null,
            snapshot = snapshot(canRestore = false),
            progressStage = ProjectionControllerRepairStage.WAITING_FOR_PHONE,
        )

        assertTrue(
            running.status.contains(
                context.getString(R.string.projection_controller_maintenance_repairing),
            ),
        )
        assertEquals(
            context.getString(R.string.carplay_repair_stage_waiting_phone),
            running.progressLabel,
        )
        assertEquals(-1, ProjectionControllerRepairUiMapper.progress(context,
            ProjectionControllerRepairStage.WAITING_FOR_PHONE, failed = false).stepIndex)
    }

    @Test
    fun progressLabelIsEmptyWhenNoStageIsRunning() {
        val idle = ProjectionControllerMaintenanceUiStateMapper.map(
            context = context,
            supported = true,
            projectionPhase = ProjectionPhase.IDLE,
            loading = false,
            failure = null,
            snapshot = snapshot(canRestore = true),
        )

        assertEquals("", idle.progressLabel)
    }

    private fun snapshot(
        canRestore: Boolean,
        firmwareKind: ProjectionControllerFirmwareKind =
            ProjectionControllerFirmwareKind.MANAGED,
    ) =
        ProjectionControllerMaintenanceSnapshot(
            backendId = "vendor-private",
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
            canRestoreOriginal = canRestore,
        )
}
