package com.geekplay

import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot
import com.geekplay.recovery.ProjectionControllerServiceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayControllerRepairPolicyTest {
    @Test
    fun offersRepairOnlyForAnIap2ReadyFailureOnAnOriginalController() {
        assertTrue(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                failureKind = CarPlayFailureKind.IAP2_READY,
                snapshot = snapshot(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL),
            ),
        )
        for (kind in CarPlayFailureKind.entries - CarPlayFailureKind.IAP2_READY) {
            assertFalse(
                CarPlayControllerRepairPolicy.shouldOfferRepair(
                    failureKind = kind,
                    snapshot = snapshot(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL),
                ),
            )
        }
    }

    @Test
    fun offersRepairWhenTheControllerExposesNoTransportListener() {
        assertTrue(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                failureKind = CarPlayFailureKind.IAP2_READY,
                snapshot = snapshot(
                    firmwareKind = ProjectionControllerFirmwareKind.UNREADABLE,
                    listenerAvailable = false,
                ),
            ),
        )
    }

    @Test
    fun refusesRepairWhenTheControllerIsUnusable() {
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(CarPlayFailureKind.IAP2_READY, null),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                CarPlayFailureKind.IAP2_READY,
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL, root = false),
            ),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                CarPlayFailureKind.IAP2_READY,
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL, candidate = null),
            ),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                CarPlayFailureKind.IAP2_READY,
                snapshot(
                    firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL,
                    pendingOperation = true,
                ),
            ),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                CarPlayFailureKind.IAP2_READY,
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.MANAGED),
            ),
        )
        // A managed controller without a listener is already replaced; repair would be refused.
        assertFalse(
            CarPlayControllerRepairPolicy.shouldOfferRepair(
                CarPlayFailureKind.IAP2_READY,
                snapshot(
                    firmwareKind = ProjectionControllerFirmwareKind.MANAGED,
                    listenerAvailable = false,
                ),
            ),
        )
    }

    @Test
    fun repairCountsAsDoneOnlyForALiveManagedController() {
        assertTrue(
            CarPlayControllerRepairPolicy.isRepaired(
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.MANAGED),
            ),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.isRepaired(
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.MANAGED, listenerAvailable = false),
            ),
        )
        assertFalse(
            CarPlayControllerRepairPolicy.isRepaired(
                snapshot(firmwareKind = ProjectionControllerFirmwareKind.ORIGINAL),
            ),
        )
        assertFalse(CarPlayControllerRepairPolicy.isRepaired(null))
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
        recoveryOperationPending = pendingOperation,
        canRestoreOriginal = false,
    )
}
