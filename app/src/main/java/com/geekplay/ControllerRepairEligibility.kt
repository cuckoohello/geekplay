package com.geekplay

import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot

/**
 * Product-wide controller facts that make a repair safe to offer.
 *
 * Protocol verticals decide which failures look controller-shaped; this object only answers
 * whether the current snapshot can be repaired at all.
 */
internal object ControllerRepairEligibility {
    fun allowsRepair(snapshot: ProjectionControllerMaintenanceSnapshot?): Boolean {
        val current = snapshot ?: return false
        // A managed controller is already replaced; the backend refuses to repair it again.
        if (current.firmwareKind == ProjectionControllerFirmwareKind.MANAGED) return false
        return current.rootAvailable &&
            current.candidateSha256 != null &&
            !current.operationPending &&
            (
                current.firmwareKind == ProjectionControllerFirmwareKind.ORIGINAL ||
                    !current.transportListenerAvailable
                )
    }

    /** The repair only counts as finished when the managed controller is live and listening. */
    fun isRepaired(snapshot: ProjectionControllerMaintenanceSnapshot?): Boolean =
        snapshot != null &&
            snapshot.firmwareKind == ProjectionControllerFirmwareKind.MANAGED &&
            snapshot.transportListenerAvailable
}
