package com.geekplay

import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryFailure
import com.geekplay.application.ConnectionDiscoveryOutcome
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.application.ConnectionTargetSelectionResult
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.projection.ProtocolId
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostConnectionDiscoveryPresenterTest {
    private val method = ConnectionMethodKey(
        ProtocolId("test-protocol"),
        ConnectionMethodId("wireless"),
    )
    private val cached = target("cached", ConnectionTargetOrigin.REMEMBERED_NETWORK)
    private val discovered = target("discovered", ConnectionTargetOrigin.PAIRED_BLUETOOTH)

    @Test
    fun mapsAllControllerStateWithoutOwningProtocolPersistence() {
        val provider = FakeProvider(method, cached, discovered)
        val worker = QueuedExecutor()
        val controller = ConnectionDiscoveryController(
            providers = listOf(provider),
            worker = worker,
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { target ->
            target.origin.name
        }

        assertEquals(listOf("cached"), presenter.state.candidates.map { it.id })
        assertEquals(
            ConnectionTargetSelectionResult.SELECTED,
            presenter.selectCandidate(method, "cached"),
        )
        assertEquals("cached", presenter.state.selectedCandidateId(method))

        assertTrue(presenter.refreshCandidates(method))
        assertTrue(presenter.state.isRefreshing(method))
        worker.runNext()

        assertFalse(presenter.state.isRefreshing(method))
        assertEquals(listOf("discovered"), presenter.state.candidates.map { it.id })
        assertEquals("PAIRED_BLUETOOTH", presenter.state.candidates.single().detail)
        assertEquals("discovered", presenter.state.selectedCandidateId(method))
    }

    @Test
    fun observerSeesOneInitialStateAndEveryMeaningfulControllerChange() {
        val provider = FakeProvider(method, cached, discovered)
        val controller = ConnectionDiscoveryController(
            providers = listOf(provider),
            worker = Executor(Runnable::run),
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { "" }
        var changes = 0
        val observation = presenter.observe { changes += 1 }

        presenter.selectCandidate(method, "cached")
        presenter.refreshCandidates(method)

        assertEquals(4, changes)
        observation.close()
        presenter.selectCandidate(method, "discovered")
        assertEquals(4, changes)
    }

    @Test
    fun refreshStateIsNamespacedPerConnectionMethod() {
        val otherMethod = ConnectionMethodKey(
            ProtocolId("future-protocol"),
            ConnectionMethodId("wifi-direct"),
        )
        val worker = QueuedExecutor()
        val controller = ConnectionDiscoveryController(
            providers = listOf(
                FakeProvider(method, cached, discovered),
                FakeProvider(
                    otherMethod,
                    target("other-cached", ConnectionTargetOrigin.REMEMBERED_NETWORK),
                    target("other-discovered", ConnectionTargetOrigin.PAIRED_BLUETOOTH),
                ),
            ),
            worker = worker,
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { "" }

        assertTrue(presenter.refreshCandidates(method))
        assertTrue(presenter.state.isRefreshing(method))
        assertFalse(presenter.state.isRefreshing(otherMethod))

        assertTrue(presenter.refreshCandidates(otherMethod))
        assertEquals(
            setOf(method, otherMethod),
            presenter.state.refreshingMethods,
        )

        worker.runNext()
        assertFalse(presenter.state.isRefreshing(method))
        assertTrue(presenter.state.isRefreshing(otherMethod))

        worker.runNext()
        assertTrue(presenter.state.refreshingMethods.isEmpty())
    }

    @Test
    fun refreshFailureIsPresentedPerMethodAndClearsAfterSuccess() {
        val provider = FakeProvider(method, cached, discovered)
        val controller = ConnectionDiscoveryController(
            providers = listOf(provider),
            worker = Executor(Runnable::run),
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { "" }

        provider.discoveryFailure = ConnectionDiscoveryFailure(
            kind = ConnectionDiscoveryFailureKind.DISCOVERY,
            code = "BluetoothUnavailable",
        )
        assertTrue(presenter.refreshCandidates(method))
        assertTrue(presenter.state.hasFailed(method))
        assertFalse(presenter.state.isRefreshing(method))
        assertEquals(listOf("cached"), presenter.state.candidates.map { it.id })

        provider.discoveryFailure = null
        assertTrue(presenter.refreshCandidates(method))
        assertFalse(presenter.state.hasFailed(method))
        assertEquals(listOf("discovered"), presenter.state.candidates.map { it.id })
    }

    @Test
    fun selectionPersistenceFailureIsNotPresentedAsRefreshFailure() {
        val provider = FakeProvider(method, cached, discovered).apply {
            persistenceFailure = IllegalStateException("storage unavailable")
        }
        val controller = ConnectionDiscoveryController(
            providers = listOf(provider),
            worker = Executor(Runnable::run),
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { "" }

        val snapshot = requireNotNull(presenter.snapshot(method))
        assertEquals(
            ConnectionDiscoveryFailureKind.SELECTION_PERSISTENCE,
            snapshot.failure?.kind,
        )
        assertFalse(presenter.state.hasFailed(method))
    }

    @Test
    fun bluetoothReadinessFailuresRemainTypedForTheHomeExperience() {
        val provider = FakeProvider(method, cached, discovered)
        val controller = ConnectionDiscoveryController(
            providers = listOf(provider),
            worker = Executor(Runnable::run),
        )
        val presenter = HostConnectionDiscoveryPresenter(controller) { "" }

        provider.discoveryFailure = ConnectionDiscoveryFailure(
            kind = ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
            code = "bluetooth-disabled",
        )
        presenter.refreshCandidates(method)
        assertTrue(presenter.state.requiresSetup(method))
        assertTrue(presenter.state.hasFailed(method))

        provider.discoveryFailure = ConnectionDiscoveryFailure(
            kind = ConnectionDiscoveryFailureKind.UNAVAILABLE,
            code = "bluetooth-unavailable",
        )
        presenter.refreshCandidates(method)
        assertTrue(presenter.state.isUnavailable(method))
        assertFalse(presenter.state.hasFailed(method))
    }

    private fun target(
        id: String,
        origin: ConnectionTargetOrigin,
    ) = ConnectionDiscoveryTarget(
        id = ConnectionTargetId(id),
        deviceName = id,
        origin = origin,
    )

    private class FakeProvider(
        override val method: ConnectionMethodKey,
        private val cached: ConnectionDiscoveryTarget,
        private val discovered: ConnectionDiscoveryTarget,
    ) : ConnectionDiscoveryProvider {
        private var selected: ConnectionTargetId? = null
        var discoveryFailure: ConnectionDiscoveryFailure? = null
        var persistenceFailure: Throwable? = null

        override fun cachedTargets(): List<ConnectionDiscoveryTarget> = listOf(cached)
        override fun selectedTarget(): ConnectionTargetId? = selected
        override fun discover(
            isCancelled: () -> Boolean,
        ): ConnectionDiscoveryOutcome {
            discoveryFailure?.let { return ConnectionDiscoveryOutcome.Failed(it) }
            return if (isCancelled()) {
                ConnectionDiscoveryOutcome.Cancelled
            } else {
                ConnectionDiscoveryOutcome.Completed(listOf(discovered))
            }
        }

        override fun persistSelection(target: ConnectionTargetId?) {
            persistenceFailure?.let { throw it }
            selected = target
        }
    }

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runNext() {
            tasks.removeFirst().run()
        }
    }
}
