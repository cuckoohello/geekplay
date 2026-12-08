package com.geekplay

import android.content.Context
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProjectionProblem
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.ui.host.HostRepairProgressUiState
import java.io.Closeable

/**
 * Owns the product-wide controller-repair offer and ladder for one protocol host.
 *
 * Protocol coordinators supply only their own failure trigger, the current problem and localized
 * presentation callbacks. Inspection, the repair command and the shared six-step ladder stay in
 * the product-level maintenance coordinator.
 */
internal class ProtocolControllerRepairController(
    private val context: Context,
    private val maintenance: ProjectionControllerMaintenanceCoordinator,
    private val runOnUiThread: (() -> Unit) -> Unit,
    private val render: () -> Unit,
    private val log: (String) -> Unit,
    private val currentProblem: () -> ProjectionProblem?,
    private val onRepairOffered: () -> Unit,
    private val onRepairing: () -> Unit,
    private val onRepairFailed: (String) -> Unit,
    private val retryConnection: () -> Boolean,
) : Closeable {
    private var handle: Closeable? = null
    private var awaitingOffer = false
    private var awaitingResult = false
    private var startingRepair = false
    private var expectedDiagnosticCode: String? = null
    private var stage: ProjectionControllerRepairStage? = null
    private var failed = false

    fun observe() {
        if (handle != null) return
        handle = maintenance.observe(
            ProjectionControllerMaintenanceObserver { state ->
                runOnUiThread { onStateChanged(state) }
            },
        )
    }

    /** Ladder facts for the home screen; null when no repair is running or has just failed. */
    fun progress(): HostRepairProgressUiState? {
        val current = stage ?: return null
        return ProjectionControllerRepairUiMapper.progress(
            context = context,
            stage = current,
            failed = failed,
        )
    }

    /**
     * Offers repair after a protocol failure that the vertical considers controller-shaped.
     *
     * The expected problem keeps a late inspection from annotating a newer, unrelated failure.
     */
    fun onProtocolFailure(
        eligible: Boolean,
        expectedProblem: ProjectionProblem?,
    ) {
        if (!eligible) {
            awaitingOffer = false
            expectedDiagnosticCode = null
            stage = null
            failed = false
            return
        }
        if (!maintenance.snapshot().supported) return
        awaitingOffer = true
        expectedDiagnosticCode = expectedProblem?.diagnosticCode
        maintenance.inspect()
    }

    /**
     * Starts a repair, stopping the active projection first when necessary.
     *
     * The maintenance backend owns privileged firmware writes and requires an idle projection.
     * The failed connection that offered the repair can still be tearing down, so a click must
     * either wait for that teardown or request it instead of being silently rejected.
     */
    fun requestRepair(
        projectionPhase: () -> ProjectionPhase,
        sourceMethod: ConnectionMethodKey,
        stopProjection: (onStopped: () -> Unit) -> Unit,
    ): Boolean {
        if (awaitingResult || startingRepair) return false
        if (projectionPhase() == ProjectionPhase.IDLE) {
            return startRepairNow(projectionPhase(), sourceMethod)
        }
        startingRepair = true
        stage = ProjectionControllerRepairStage.PREPARING
        failed = false
        log("Projection is active; stopping it before controller repair")
        onRepairing()
        stopProjection {
            runOnUiThread {
                startingRepair = false
                val phase = projectionPhase()
                if (phase == ProjectionPhase.IDLE) {
                    startRepairNow(phase, sourceMethod)
                } else {
                    onRepairFailed("projection-stop-incomplete")
                }
            }
        }
        return true
    }

    private fun startRepairNow(
        projectionPhase: ProjectionPhase,
        sourceMethod: ConnectionMethodKey,
    ): Boolean {
        if (!maintenance.canRepairProjectionController(projectionPhase)) {
            log("Controller repair rejected: not allowed in the current state")
            onRepairFailed("repair-not-allowed")
            return false
        }
        if (!maintenance.repair(sourceMethod)) {
            log("Controller repair rejected: maintenance backend is busy")
            onRepairFailed("maintenance-busy")
            return false
        }
        awaitingOffer = false
        awaitingResult = true
        stage = ProjectionControllerRepairStage.PREPARING
        failed = false
        log("Controller repair started; reconnecting after it completes")
        onRepairing()
        return true
    }

    /** Ends the current repair story before a new connection attempt starts. */
    fun reset() {
        awaitingOffer = false
        awaitingResult = false
        startingRepair = false
        expectedDiagnosticCode = null
        stage = null
        failed = false
    }

    private fun onStateChanged(state: ProjectionControllerMaintenanceState) {
        if (state.loading) {
            // Only our own repair may drive the ladder; an unrelated inspect shares this state.
            if (awaitingResult) {
                stage = state.progressStage ?: stage
                render()
            }
            return
        }
        if (awaitingResult) {
            awaitingResult = false
            val snapshot = state.snapshot
            if (state.failureType == null && ControllerRepairEligibility.isRepaired(snapshot)) {
                log("Controller repair completed; retrying the connection")
                if (!retryConnection()) {
                    log("Controller repair finished but the connection did not restart")
                    render()
                }
            } else {
                stage = state.progressStage ?: stage
                failed = true
                val reason = repairFailureReason(state)
                log("Controller repair failed: $reason")
                onRepairFailed(reason)
            }
            return
        }
        if (!awaitingOffer) return
        awaitingOffer = false
        val snapshot = state.snapshot ?: return
        if (!ControllerRepairEligibility.allowsRepair(snapshot)) return
        val problem = currentProblem() ?: return
        if (expectedDiagnosticCode != null && problem.diagnosticCode != expectedDiagnosticCode) return
        stage = null
        failed = false
        onRepairOffered()
    }

    /** `code: detail` so the failing firmware stage survives into the UI and the log. */
    private fun repairFailureReason(state: ProjectionControllerMaintenanceState): String {
        val code = state.failureType ?: "unverified-firmware"
        val detail = state.failureDetail?.trim().orEmpty()
        return if (detail.isEmpty() || detail == code) code else "$code: $detail"
    }

    override fun close() {
        handle?.close()
        handle = null
    }
}
