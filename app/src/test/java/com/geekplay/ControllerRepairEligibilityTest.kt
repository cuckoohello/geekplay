package com.geekplay

import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerServiceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerRepairEligibilityTest {
    @Test
    fun allowsRepairOnAnOriginalController() {
        assertTrue(
            ControllerRepairEligibility.allowsRepair(
                snapshot(ProjectionControllerFirmwareKind.ORIGINAL),
            ),
        )
    }

    @Test
    fun allowsRepairWhenTheControllerExposesNoTransportListener() {
        assertTrue(
            ControllerRepairEligibility.allowsRepair(
                snapshot(
                    ProjectionControllerFirmwareKind.UNREADABLE,
                    listenerAvailable = false,
                ),
            ),
        )
    }

    @Test
    fun refusesRepairWhenTheControllerIsUnusable() {
        assertFalse(ControllerRepairEligibility.allowsRepair(null))
        assertFalse(
            ControllerRepairEligibility.allowsRepair(
                snapshot(ProjectionControllerFirmwareKind.ORIGINAL, root = false),
            ),
        )
        assertFalse(
            ControllerRepairEligibility.allowsRepair(
                snapshot(ProjectionControllerFirmwareKind.ORIGINAL, candidate = null),
            ),
        )
        assertFalse(
            ControllerRepairEligibility.allowsRepair(
                snapshot(
                    ProjectionControllerFirmwareKind.ORIGINAL,
                    pendingOperation = true,
                ),
            ),
        )
        assertFalse(
            ControllerRepairEligibility.allowsRepair(
                snapshot(ProjectionControllerFirmwareKind.MANAGED),
            ),
        )
        // A managed controller without a listener is already replaced; repair would be refused.
        assertFalse(
            ControllerRepairEligibility.allowsRepair(
                snapshot(
                    ProjectionControllerFirmwareKind.MANAGED,
                    listenerAvailable = false,
                ),
            ),
        )
    }

    @Test
    fun repairCountsAsDoneOnlyForALiveManagedController() {
        assertTrue(
            ControllerRepairEligibility.isRepaired(
                snapshot(ProjectionControllerFirmwareKind.MANAGED),
            ),
        )
        assertFalse(
            ControllerRepairEligibility.isRepaired(
                snapshot(
                    ProjectionControllerFirmwareKind.MANAGED,
                    listenerAvailable = false,
                ),
            ),
        )
        assertFalse(
            ControllerRepairEligibility.isRepaired(
                snapshot(ProjectionControllerFirmwareKind.ORIGINAL),
            ),
        )
        assertFalse(ControllerRepairEligibility.isRepaired(null))
    }

    private fun snapshot(
        firmwareKind: ProjectionControllerFirmwareKind,
        root: Boolean = true,
        candidate: String? = "candidate-sha",
        pendingOperation: Boolean = false,
        listenerAvailable: Boolean = true,
    ) = ProjectionControllerMaintenanceSnapshot(
        backendId = "test",
        rootAvailable = root,
        systemMountReadOnly = true,
        serviceState = ProjectionControllerServiceState.RUNNING,
        transportListenerAvailable = listenerAvailable,
        firmwareKind = firmwareKind,
        backupKind = ProjectionControllerFirmwareKind.UNREADABLE,
        systemSha256 = null,
        backupSha256 = null,
        candidateSha256 = candidate,
        operationPending = pendingOperation,
        canRestoreOriginal = false,
    )
}
