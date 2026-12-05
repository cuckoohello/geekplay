package com.geekplay.application

import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionTargetId
import java.io.Closeable
import java.util.Collections
import java.util.concurrent.Executor

enum class ConnectionTargetOrigin {
    PAIRED_BLUETOOTH,
    REMEMBERED_NETWORK,
}

data class BondedBluetoothCandidate(val address: String, val isSmartphone: Boolean)

data class ConnectionDiscoveryTarget(
    val id: ConnectionTargetId,
    val deviceName: String,
    val origin: ConnectionTargetOrigin,
    val endpointHint: String? = null,
    val bondedBluetooth: BondedBluetoothCandidate? = null,
) {
    init {
        require(deviceName.isNotBlank()) { "Connection target name must not be blank" }
        require(endpointHint == null || endpointHint.isNotBlank()) {
            "Connection target endpoint hint must be null or non-blank"
        }
    }
}

enum class ConnectionDiscoveryFailureKind {
    DISCOVERY,
    SETUP_REQUIRED,
    UNAVAILABLE,
    SELECTION_PERSISTENCE,
}

data class ConnectionDiscoveryFailure(
    val kind: ConnectionDiscoveryFailureKind,
    val code: String,
) {
    init {
        require(code.isNotBlank() && code == code.trim())
    }
}

class ConnectionDiscoverySnapshot(
    val method: ConnectionMethodKey,
    val generation: Long,
    val refreshing: Boolean,
    targets: List<ConnectionDiscoveryTarget>,
    val selectedTarget: ConnectionTargetId?,
    val failure: ConnectionDiscoveryFailure? = null,
) {
    val targets: List<ConnectionDiscoveryTarget> =
        Collections.unmodifiableList(ArrayList(targets))

    fun copy(
        generation: Long = this.generation,
        refreshing: Boolean = this.refreshing,
        targets: List<ConnectionDiscoveryTarget> = this.targets,
        selectedTarget: ConnectionTargetId? = this.selectedTarget,
        failure: ConnectionDiscoveryFailure? = this.failure,
    ): ConnectionDiscoverySnapshot = ConnectionDiscoverySnapshot(
        method = method,
        generation = generation,
        refreshing = refreshing,
        targets = targets,
        selectedTarget = selectedTarget,
        failure = failure,
    )
}

interface ConnectionDiscoveryProvider {
    val method: ConnectionMethodKey

    fun cachedTargets(): List<ConnectionDiscoveryTarget>
    fun selectedTarget(): ConnectionTargetId?
    fun discover(isCancelled: () -> Boolean): ConnectionDiscoveryOutcome
    fun persistSelection(target: ConnectionTargetId?)
}

sealed interface ConnectionDiscoveryOutcome {
    class Completed(
        targets: List<ConnectionDiscoveryTarget>,
    ) : ConnectionDiscoveryOutcome {
        val targets: List<ConnectionDiscoveryTarget> =
            Collections.unmodifiableList(ArrayList(targets))
    }

    data class Failed(
        val failure: ConnectionDiscoveryFailure,
    ) : ConnectionDiscoveryOutcome

    data object Cancelled : ConnectionDiscoveryOutcome
}

fun interface ConnectionDiscoveryObserver {
    fun onChanged(snapshot: ConnectionDiscoverySnapshot)
}

enum class ConnectionTargetSelectionResult {
    SELECTED,
    TARGET_NOT_OFFERED,
    METHOD_NOT_REGISTERED,
    PERSISTENCE_FAILED,
}

/**
 * Owns method-scoped target discovery, selection and callback generations.
 *
 * Providers perform bounded I/O and persistence; this controller owns which result is current.
 * A completion from an older generation is ignored even when the provider could not be cancelled.
 */
class ConnectionDiscoveryController(
    providers: List<ConnectionDiscoveryProvider>,
    private val worker: Executor,
    private val callbackExecutor: Executor = Executor(Runnable::run),
) : Closeable {
    private val lock = Any()
    private val providers = providers.associateBy(ConnectionDiscoveryProvider::method)
    private val observers = linkedSetOf<ConnectionDiscoveryObserver>()
    private val snapshots = linkedMapOf<ConnectionMethodKey, ConnectionDiscoverySnapshot>()
    private var closed = false

    init {
        require(this.providers.size == providers.size) {
            "Duplicate connection discovery provider"
        }
        providers.forEach { provider ->
            snapshots[provider.method] = snapshotFromCache(provider, generation = 0)
        }
    }

    fun snapshots(): List<ConnectionDiscoverySnapshot> = synchronized(lock) {
        snapshots.values.toList()
    }

    fun snapshot(method: ConnectionMethodKey): ConnectionDiscoverySnapshot? =
        synchronized(lock) { snapshots[method] }

    fun observe(observer: ConnectionDiscoveryObserver): Closeable {
        val initial = synchronized(lock) {
            check(!closed) { "Connection discovery controller is closed" }
            observers += observer
            snapshots.values.toList()
        }
        initial.forEach(observer::onChanged)
        return Closeable {
            synchronized(lock) {
                observers -= observer
            }
        }
    }

    fun refresh(method: ConnectionMethodKey): Boolean {
        val started = synchronized(lock) {
            if (closed) return false
            val provider = providers[method] ?: return false
            val current = requireNotNull(snapshots[method])
            if (current.refreshing) return false
            val next = current.copy(
                generation = current.generation + 1,
                refreshing = true,
                failure = null,
            )
            snapshots[method] = next
            Refresh(provider, next.generation, next)
        }
        publish(started.snapshot)
        try {
            worker.execute {
                val result = runCatching {
                    started.provider.discover {
                        synchronized(lock) {
                            closed ||
                                snapshots[method]?.generation != started.generation
                        }
                    }
                }
                try {
                    callbackExecutor.execute {
                        completeRefresh(started, result)
                    }
                } catch (error: Throwable) {
                    completeRefresh(started, Result.failure(error))
                }
            }
        } catch (error: Throwable) {
            completeRefresh(started, Result.failure(error))
        }
        return true
    }

    fun reloadCached(method: ConnectionMethodKey): Boolean {
        val changed = synchronized(lock) {
            if (closed) return false
            val provider = providers[method] ?: return false
            val current = requireNotNull(snapshots[method])
            snapshotFromCache(provider, current.generation + 1)
                .also { snapshots[method] = it }
        }
        publish(changed)
        return true
    }

    fun cancel(method: ConnectionMethodKey): Boolean {
        val cancelled = synchronized(lock) {
            val current = snapshots[method] ?: return false
            if (!current.refreshing) return false
            current.copy(
                generation = current.generation + 1,
                refreshing = false,
            ).also { snapshots[method] = it }
        }
        publish(cancelled)
        return true
    }

    fun select(
        method: ConnectionMethodKey,
        target: ConnectionTargetId?,
    ): ConnectionTargetSelectionResult {
        val selected = synchronized(lock) {
            if (closed) return ConnectionTargetSelectionResult.METHOD_NOT_REGISTERED
            val provider = providers[method]
                ?: return ConnectionTargetSelectionResult.METHOD_NOT_REGISTERED
            val current = requireNotNull(snapshots[method])
            if (target != null && current.targets.none { it.id == target }) {
                return ConnectionTargetSelectionResult.TARGET_NOT_OFFERED
            }
            if (runCatching { provider.persistSelection(target) }.isFailure) {
                return ConnectionTargetSelectionResult.PERSISTENCE_FAILED
            }
            current.copy(selectedTarget = target).also { snapshots[method] = it }
        }
        publish(selected)
        return ConnectionTargetSelectionResult.SELECTED
    }

    override fun close() {
        val cancelled = synchronized(lock) {
            if (closed) return
            closed = true
            val next = snapshots.mapValues { (_, snapshot) ->
                snapshot.copy(
                    generation = snapshot.generation + 1,
                    refreshing = false,
                )
            }
            snapshots.clear()
            snapshots.putAll(next)
            observers.clear()
            next.values.toList()
        }
        // Observers have been detached. Advancing generations is sufficient to invalidate work.
        check(cancelled.all { !it.refreshing })
    }

    private fun completeRefresh(
        refresh: Refresh,
        result: Result<ConnectionDiscoveryOutcome>,
    ) {
        val completed = synchronized(lock) {
            if (closed || snapshots[refresh.provider.method]?.generation != refresh.generation) {
                return
            }
            val next = when (val outcome = result.getOrNull()) {
                is ConnectionDiscoveryOutcome.Completed -> {
                    val targets = outcome.targets
                    val uniqueTargets = targets.distinctBy(ConnectionDiscoveryTarget::id)
                    val selection = resolveSelection(refresh.provider, uniqueTargets)
                    refresh.snapshot.copy(
                        refreshing = false,
                        targets = uniqueTargets,
                        selectedTarget = selection.target,
                        failure = selection.failure,
                    )
                }
                is ConnectionDiscoveryOutcome.Failed ->
                    refresh.snapshot.copy(
                        refreshing = false,
                        failure = outcome.failure,
                    )
                ConnectionDiscoveryOutcome.Cancelled ->
                    refresh.snapshot.copy(refreshing = false)
                null ->
                    refresh.snapshot.copy(
                        refreshing = false,
                        failure = ConnectionDiscoveryFailure(
                            kind = ConnectionDiscoveryFailureKind.DISCOVERY,
                            code = result.exceptionOrNull()?.javaClass?.simpleName
                                ?.takeIf(String::isNotBlank)
                                ?: "discovery-failed",
                        ),
                    )
            }
            snapshots[refresh.provider.method] = next
            next
        }
        publish(completed)
    }

    private fun snapshotFromCache(
        provider: ConnectionDiscoveryProvider,
        generation: Long,
    ): ConnectionDiscoverySnapshot {
        val targets = provider.cachedTargets().distinctBy(ConnectionDiscoveryTarget::id)
        val selection = resolveSelection(provider, targets)
        return ConnectionDiscoverySnapshot(
            method = provider.method,
            generation = generation,
            refreshing = false,
            targets = targets,
            selectedTarget = selection.target,
            failure = selection.failure,
        )
    }

    private fun resolveSelection(
        provider: ConnectionDiscoveryProvider,
        targets: List<ConnectionDiscoveryTarget>,
    ): ResolvedSelection {
        val persisted = provider.selectedTarget()
            ?.takeIf { selected -> targets.any { it.id == selected } }
        if (persisted != null) return ResolvedSelection(persisted)
        val onlyTarget = targets.singleOrNull()?.id ?: return ResolvedSelection(null)
        return runCatching {
            provider.persistSelection(onlyTarget)
            ResolvedSelection(onlyTarget)
        }.getOrElse { error ->
            ResolvedSelection(
                target = null,
                failure = ConnectionDiscoveryFailure(
                    kind = ConnectionDiscoveryFailureKind.SELECTION_PERSISTENCE,
                    code = error.javaClass.simpleName.takeIf(String::isNotBlank)
                        ?: "selection-persistence-failed",
                ),
            )
        }
    }

    private fun publish(snapshot: ConnectionDiscoverySnapshot) {
        val currentObservers = synchronized(lock) {
            if (closed) return
            observers.toList()
        }
        currentObservers.forEach { it.onChanged(snapshot) }
    }

    private data class Refresh(
        val provider: ConnectionDiscoveryProvider,
        val generation: Long,
        val snapshot: ConnectionDiscoverySnapshot,
    )

    private data class ResolvedSelection(
        val target: ConnectionTargetId?,
        val failure: ConnectionDiscoveryFailure? = null,
    )
}
