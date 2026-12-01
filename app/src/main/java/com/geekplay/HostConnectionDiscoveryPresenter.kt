package com.geekplay

import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryObserver
import com.geekplay.application.ConnectionDiscoverySnapshot
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetSelectionResult
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.ui.host.HostConnectionDiscoveryUiState
import com.geekplay.ui.host.HostWirelessProjectionCandidate
import java.io.Closeable

/**
 * Protocol-neutral presentation owner for device discovery.
 *
 * Protocol providers own discovery and persistence. This presenter owns the one host-facing
 * projection of every method snapshot, so protocol coordinators do not duplicate candidate,
 * selection and refreshing state or interpret another protocol's persistence model.
 */
internal class HostConnectionDiscoveryPresenter(
    private val controller: ConnectionDiscoveryController,
    private val candidateDetail: (ConnectionDiscoveryTarget) -> String,
) : Closeable {
    private val observers = linkedSetOf<() -> Unit>()
    private val snapshots = linkedMapOf<ConnectionMethodKey, ConnectionDiscoverySnapshot>()
    private val observation: Closeable
    private var closed = false

    init {
        controller.snapshots().forEach { snapshot ->
            snapshots[snapshot.method] = snapshot
        }
        observation = controller.observe(
            ConnectionDiscoveryObserver { snapshot ->
                if (closed) return@ConnectionDiscoveryObserver
                snapshots[snapshot.method] = snapshot
                observers.toList().forEach { it() }
            },
        )
    }

    val state: HostConnectionDiscoveryUiState
        get() = HostConnectionDiscoveryUiState(
            candidates = snapshots.values.flatMap { snapshot ->
                snapshot.targets.map { target ->
                    HostWirelessProjectionCandidate(
                        id = target.id.value,
                        name = target.deviceName,
                        detail = candidateDetail(target),
                        methodKey = snapshot.method,
                    )
                }
            },
            selectedCandidateIds = snapshots.values.mapNotNull { snapshot ->
                snapshot.selectedTarget?.let { snapshot.method to it.value }
            }.toMap(),
            refreshingMethods = snapshots.values
                .filter(ConnectionDiscoverySnapshot::refreshing)
                .mapTo(linkedSetOf(), ConnectionDiscoverySnapshot::method),
            failedMethods = snapshots.values
                .filter {
                    it.failure?.kind in setOf(
                        ConnectionDiscoveryFailureKind.DISCOVERY,
                        ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
                    )
                }
                .mapTo(linkedSetOf(), ConnectionDiscoverySnapshot::method),
            setupRequiredMethods = snapshots.values
                .filter {
                    it.failure?.kind ==
                        ConnectionDiscoveryFailureKind.SETUP_REQUIRED
                }
                .mapTo(linkedSetOf(), ConnectionDiscoverySnapshot::method),
            unavailableMethods = snapshots.values
                .filter {
                    it.failure?.kind ==
                        ConnectionDiscoveryFailureKind.UNAVAILABLE
                }
                .mapTo(linkedSetOf(), ConnectionDiscoverySnapshot::method),
        )

    fun observe(observer: () -> Unit): Closeable {
        check(!closed) { "Connection discovery presenter is closed" }
        observers += observer
        observer()
        return Closeable { observers -= observer }
    }

    fun refreshCandidates(method: ConnectionMethodKey): Boolean =
        controller.refresh(method)

    fun reloadCached(method: ConnectionMethodKey): Boolean =
        controller.reloadCached(method)

    fun selectCandidate(
        method: ConnectionMethodKey,
        candidateId: String,
        onRejected: (ConnectionTargetSelectionResult) -> Unit = {},
    ): ConnectionTargetSelectionResult =
        controller.select(method, ConnectionTargetId(candidateId)).also { result ->
            if (result != ConnectionTargetSelectionResult.SELECTED) onRejected(result)
        }

    fun snapshot(method: ConnectionMethodKey): ConnectionDiscoverySnapshot? =
        snapshots[method]

    override fun close() {
        if (closed) return
        closed = true
        observers.clear()
        observation.close()
        snapshots.clear()
    }
}
