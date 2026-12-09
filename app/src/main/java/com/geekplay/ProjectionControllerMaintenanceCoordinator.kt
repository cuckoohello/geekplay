package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.maintenance.ProjectionControllerFirmwareKind
import com.geekplay.maintenance.ProjectionControllerInspectionResult
import com.geekplay.maintenance.ProjectionControllerMaintenanceBackend
import com.geekplay.maintenance.ProjectionControllerMaintenanceSnapshot
import com.geekplay.maintenance.ProjectionControllerRepairResult
import com.geekplay.maintenance.ProjectionControllerRepairStage
import com.geekplay.maintenance.ProjectionControllerRestoreResult
import java.io.Closeable
import java.util.concurrent.Executor

internal data class ProjectionControllerMaintenanceState(
    val supported: Boolean = false,
    val loading: Boolean = false,
    val failureType: String? = null,
    /** Backend detail for [failureType]; carries the failing firmware stage when one is known. */
    val failureDetail: String? = null,
    /** Last repair milestone reported by the backend; kept on failure to name the failing step. */
    val progressStage: com.geekplay.maintenance.ProjectionControllerRepairStage? = null,
    val snapshot: ProjectionControllerMaintenanceSnapshot? = null,
)

internal fun interface ProjectionControllerMaintenanceObserver {
    fun onChanged(state: ProjectionControllerMaintenanceState)
}

internal class ProjectionControllerMaintenanceCoordinator(
    private val backend: ProjectionControllerMaintenanceBackend?,
    private val worker: Executor,
    private val callbackExecutor: Executor,
) {
    private val lock = Any()
    private val observers = linkedSetOf<ProjectionControllerMaintenanceObserver>()
    private var state = ProjectionControllerMaintenanceState(supported = backend != null)

    fun snapshot(): ProjectionControllerMaintenanceState = synchronized(lock) { state }

    /** True while inspection or a controller repair owns the maintenance backend. */
    fun isBusy(): Boolean = snapshot().loading

    fun observe(observer: ProjectionControllerMaintenanceObserver): Closeable {
        val current = synchronized(lock) {
            observers += observer
            state
        }
        observer.onChanged(current)
        return Closeable {
            synchronized(lock) { observers -= observer }
        }
    }

    fun inspect(): Boolean = startOperation { provider ->
        when (val result = provider.inspectController()) {
            is ProjectionControllerInspectionResult.Ready ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    snapshot = result.snapshot,
                )
            is ProjectionControllerInspectionResult.Failed ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    failureType = result.failure.code,
                    failureDetail = result.failure.detail,
                )
        }
    }

    fun restoreOriginal(): Boolean = startOperation { provider ->
        when (val result = provider.restoreOriginalController()) {
            is ProjectionControllerRestoreResult.Restored ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    snapshot = result.snapshot,
                )
            is ProjectionControllerRestoreResult.Failed ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    failureType = result.failure.code,
                    failureDetail = result.failure.detail,
                )
        }
    }

    fun repair(sourceMethod: ConnectionMethodKey): Boolean =
        startRepairOperation { provider, onProgress ->
            provider.repairController(sourceMethod, onProgress)
        }

    fun replaceDirectly(): Boolean =
        startRepairOperation { provider, onProgress ->
            provider.replaceControllerDirectly(onProgress)
        }

    private fun startRepairOperation(
        operation: (
            provider: ProjectionControllerMaintenanceBackend,
            onProgress: (ProjectionControllerRepairStage) -> Unit,
        ) -> ProjectionControllerRepairResult,
    ): Boolean {
        val provider = backend ?: return false
        synchronized(lock) {
            if (state.loading) return false
            state = state.copy(
                loading = true,
                failureType = null,
                failureDetail = null,
                progressStage = null,
            )
        }
        publish()
        worker.execute {
            val result = try {
                when (val repaired = operation(provider, ::publishProgress)) {
                    is ProjectionControllerRepairResult.Repaired ->
                        ProjectionControllerMaintenanceState(
                            supported = true,
                            snapshot = repaired.snapshot,
                        )
                    is ProjectionControllerRepairResult.Failed ->
                        ProjectionControllerMaintenanceState(
                            supported = true,
                            failureType = repaired.failure.code,
                            failureDetail = repaired.failure.detail,
                        )
                }
            } catch (error: Throwable) {
                ProjectionControllerMaintenanceState(
                    supported = true,
                    failureType = error.javaClass.simpleName,
                    failureDetail = error.message,
                )
            }
            synchronized(lock) {
                // Keep the last milestone so a failed repair can name the step it stopped at.
                state = result.copy(progressStage = state.progressStage)
            }
            publish()
        }
        return true
    }

    private fun publishProgress(stage: ProjectionControllerRepairStage) {
        val changed = synchronized(lock) {
            if (!state.loading || state.progressStage == stage) {
                false
            } else {
                state = state.copy(progressStage = stage)
                true
            }
        }
        if (changed) publish()
    }

    fun canRepairProjectionController(projectionPhase: ProjectionPhase): Boolean {
        val current = snapshot()
        return canRepairProjectionController(
            projectionPhase = projectionPhase,
            loading = current.loading,
            snapshot = current.snapshot,
        )
    }

    fun replaceDirectlyIfAllowed(projectionPhase: ProjectionPhase): Boolean {
        if (!canRepairProjectionController(projectionPhase)) return false
        return replaceDirectly()
    }

    fun restoreOriginalIfAllowed(projectionPhase: ProjectionPhase): Boolean {
        val current = snapshot()
        val allowed = canRestoreOriginalProjectionController(
            projectionPhase = projectionPhase,
            loading = current.loading,
            snapshot = current.snapshot,
        )
        if (!allowed) return false
        return restoreOriginal()
    }

    private fun startOperation(
        operation: (ProjectionControllerMaintenanceBackend) ->
            ProjectionControllerMaintenanceState,
    ): Boolean {
        val provider = backend ?: return false
        synchronized(lock) {
            if (state.loading) return false
            state = state.copy(loading = true, failureType = null, failureDetail = null)
        }
        publish()
        worker.execute {
            val next = runCatching { operation(provider) }.getOrElse { error ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    failureType = error.javaClass.simpleName,
                    failureDetail = error.message,
                )
            }
            synchronized(lock) { state = next }
            publish()
        }
        return true
    }

    private fun publish() {
        val (snapshot, subscribers) = synchronized(lock) { state to observers.toList() }
        callbackExecutor.execute {
            subscribers.forEach { observer ->
                runCatching { observer.onChanged(snapshot) }
            }
        }
    }
}

/** Single eligibility rule shared by the home action, settings button and command gate. */
internal fun canRepairProjectionController(
    projectionPhase: ProjectionPhase,
    loading: Boolean,
    snapshot: ProjectionControllerMaintenanceSnapshot?,
): Boolean =
    projectionPhase == ProjectionPhase.IDLE &&
        !loading &&
        snapshot?.rootAvailable == true &&
        snapshot.candidateSha256 != null &&
        snapshot.firmwareKind != ProjectionControllerFirmwareKind.MANAGED &&
        !snapshot.operationPending

/**
 * Single restore eligibility rule shared by the settings page and command gate.
 *
 * Restore stays available while an operation is pending: it is the safe way to clear a stale
 * operation whose firmware is no longer in a stable read-only/running state.
 */
internal fun canRestoreOriginalProjectionController(
    projectionPhase: ProjectionPhase,
    loading: Boolean,
    snapshot: ProjectionControllerMaintenanceSnapshot?,
): Boolean =
    projectionPhase == ProjectionPhase.IDLE &&
        !loading &&
        snapshot?.canRestoreOriginal == true
