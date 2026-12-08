package com.geekplay

import com.geekplay.orchestration.CarPlayFailureKind
import com.geekplay.recovery.ProjectionControllerFirmwareKind
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot

/**
 * Decides whether one CarPlay failure can be explained by the head unit's own projection
 * controller and repaired in place.
 *
 * The policy is protocol-agnostic data: it never names a vendor or a private transport. E01 reaches
 * it only because its platform registers a controller-maintenance backend, which is also what makes
 * [snapshot] non-null. Hosts without that backend never offer the repair action.
 */
internal object CarPlayControllerRepairPolicy {
    /**
     * True only for an iAP2-ready failure that the current snapshot proves repairable:
     * root is available, a verified candidate firmware is installed as payload, no operation is
     * pending, and the controller is either original or not even exposing its SPP listener.
     *
     * The projection phase is deliberately not part of this decision. The failure that triggers
     * the offer already proves this protocol has no live session, and a phase sampled while the
     * failed session is still tearing down would silently drop the offer. Writes stay gated by
     * [ProjectionControllerMaintenanceCoordinator.canRepairProjectionController] at click time.
     */
    fun shouldOfferRepair(
        failureKind: CarPlayFailureKind?,
        snapshot: ProjectionControllerMaintenanceSnapshot?,
    ): Boolean {
        if (failureKind != CarPlayFailureKind.IAP2_READY) return false
        val current = snapshot ?: return false
        // A managed controller is already replaced; the backend refuses to repair it again, so
        // offering the action would only produce a guaranteed failure.
        if (current.firmwareKind == ProjectionControllerFirmwareKind.MANAGED) return false
        return current.rootAvailable &&
            current.candidateSha256 != null &&
            !current.recoveryOperationPending &&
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
