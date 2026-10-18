package com.geekplay

import com.geekplay.application.ProjectionPhase
import com.geekplay.recovery.ProjectionControllerInspectionResult
import com.geekplay.recovery.ProjectionControllerMaintenanceBackend
import com.geekplay.recovery.ProjectionControllerMaintenanceSnapshot
import com.geekplay.recovery.ProjectionControllerRestoreResult
import java.io.Closeable
import java.util.concurrent.Executor

internal data class ProjectionControllerMaintenanceState(
    val supported: Boolean = false,
    val loading: Boolean = false,
    val failureType: String? = null,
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
                )
        }
    }

    fun restoreOriginalIfAllowed(projectionPhase: ProjectionPhase): Boolean {
        val current = snapshot()
        if (
            projectionPhase != ProjectionPhase.IDLE ||
            current.loading ||
            current.snapshot?.canRestoreOriginal != true
        ) {
            return false
        }
        return restoreOriginal()
    }

    private fun startOperation(
        operation: (ProjectionControllerMaintenanceBackend) ->
            ProjectionControllerMaintenanceState,
    ): Boolean {
        val provider = backend ?: return false
        synchronized(lock) {
            if (state.loading) return false
            state = state.copy(loading = true, failureType = null)
        }
        publish()
        worker.execute {
            val next = runCatching { operation(provider) }.getOrElse { error ->
                ProjectionControllerMaintenanceState(
                    supported = true,
                    failureType = error.javaClass.simpleName,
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
