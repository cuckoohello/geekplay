package com.geekplay.application

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.projection.ProtocolId
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionDiscoveryControllerTest {
    private val carPlay = ConnectionMethodKey(
        ProtocolId("carplay"),
        ConnectionMethodId("bluetooth-bootstrap"),
    )
    private val carLife = ConnectionMethodKey(
        ProtocolId("carlife"),
        ConnectionMethodId("wifi-direct"),
    )

    @Test
    fun methodsRefreshIndependentlyAndPublishMethodScopedSnapshots() {
        val worker = ManualExecutor()
        val carPlayProvider = FakeProvider(carPlay, mutableListOf(target("iphone")))
        val carLifeProvider = FakeProvider(carLife, mutableListOf(target("android")))
        val controller = ConnectionDiscoveryController(
            listOf(carPlayProvider, carLifeProvider),
            worker,
        )
        val observed = mutableListOf<ConnectionDiscoverySnapshot>()
        controller.observe { observed += it }

        assertTrue(controller.refresh(carPlay))
        assertTrue(controller.refresh(carLife))
        assertTrue(requireNotNull(controller.snapshot(carPlay)).refreshing)
        assertTrue(requireNotNull(controller.snapshot(carLife)).refreshing)

        carPlayProvider.discovered =
            ConnectionDiscoveryOutcome.Completed(listOf(target("new-iphone")))
        worker.runNext()

        assertEquals(
            listOf("new-iphone"),
            requireNotNull(controller.snapshot(carPlay)).targets.map { it.id.value },
        )
        assertTrue(requireNotNull(controller.snapshot(carLife)).refreshing)
        assertTrue(observed.any { it.method == carPlay && it.refreshing })
        assertTrue(observed.any { it.method == carLife && it.refreshing })

        carLifeProvider.discovered =
            ConnectionDiscoveryOutcome.Completed(listOf(target("new-android")))
        worker.runNext()

        assertFalse(requireNotNull(controller.snapshot(carLife)).refreshing)
        assertEquals(
            listOf("new-android"),
            requireNotNull(controller.snapshot(carLife)).targets.map { it.id.value },
        )
    }

    @Test
    fun cancelledAndReloadedGenerationRejectsLateDiscoveryCompletion() {
        val worker = ManualExecutor()
        val cached = mutableListOf(target("cached"))
        val provider = FakeProvider(carPlay, cached)
        val controller = ConnectionDiscoveryController(listOf(provider), worker)

        assertTrue(controller.refresh(carPlay))
        provider.discovered = ConnectionDiscoveryOutcome.Completed(listOf(target("stale")))
        assertTrue(controller.cancel(carPlay))
        cached.clear()
        cached += target("current-cache")
        assertTrue(controller.reloadCached(carPlay))

        worker.runNext()

        val snapshot = requireNotNull(controller.snapshot(carPlay))
        assertEquals(listOf("current-cache"), snapshot.targets.map { it.id.value })
        assertFalse(snapshot.refreshing)
        assertNull(snapshot.failure)
    }

    @Test
    fun selectionMustBelongToTheOfferedMethodAndPersistenceIsScoped() {
        val carPlayProvider = FakeProvider(carPlay, mutableListOf(target("same-id")))
        val carLifeProvider = FakeProvider(carLife, mutableListOf(target("android")))
        val controller = ConnectionDiscoveryController(
            listOf(carPlayProvider, carLifeProvider),
            Executor(Runnable::run),
        )

        assertEquals(
            ConnectionTargetSelectionResult.TARGET_NOT_OFFERED,
            controller.select(carLife, ConnectionTargetId("same-id")),
        )
        assertEquals(ConnectionTargetId("android"), carLifeProvider.persistedSelection)
        assertEquals(
            ConnectionTargetSelectionResult.SELECTED,
            controller.select(carPlay, ConnectionTargetId("same-id")),
        )
        assertEquals(ConnectionTargetId("same-id"), carPlayProvider.persistedSelection)
        assertEquals(
            ConnectionTargetId("same-id"),
            requireNotNull(controller.snapshot(carPlay)).selectedTarget,
        )
        assertEquals(
            ConnectionTargetId("android"),
            requireNotNull(controller.snapshot(carLife)).selectedTarget,
        )
    }

    @Test
    fun refreshedSingleOfferReplacesPersistedSelectionThatIsNoLongerOffered() {
        val worker = ManualExecutor()
        val provider = FakeProvider(
            carPlay,
            mutableListOf(target("selected"), target("other")),
        ).apply {
            persistedSelection = ConnectionTargetId("selected")
        }
        val controller = ConnectionDiscoveryController(listOf(provider), worker)

        assertEquals(
            ConnectionTargetId("selected"),
            requireNotNull(controller.snapshot(carPlay)).selectedTarget,
        )
        provider.discovered =
            ConnectionDiscoveryOutcome.Completed(listOf(target("other")))
        controller.refresh(carPlay)
        worker.runNext()

        assertEquals(
            ConnectionTargetId("other"),
            requireNotNull(controller.snapshot(carPlay)).selectedTarget,
        )
        assertEquals(ConnectionTargetId("other"), provider.persistedSelection)
    }

    @Test
    fun aSingleOfferedDeviceIsSelectedAndPersistedButMultipleDevicesAreNotGuessed() {
        val singleProvider = FakeProvider(carPlay, mutableListOf(target("only")))
        val multipleProvider = FakeProvider(
            carLife,
            mutableListOf(target("first"), target("second")),
        )
        val controller = ConnectionDiscoveryController(
            listOf(singleProvider, multipleProvider),
            Executor(Runnable::run),
        )

        assertEquals(
            ConnectionTargetId("only"),
            requireNotNull(controller.snapshot(carPlay)).selectedTarget,
        )
        assertEquals(ConnectionTargetId("only"), singleProvider.persistedSelection)
        assertNull(requireNotNull(controller.snapshot(carLife)).selectedTarget)
        assertNull(multipleProvider.persistedSelection)
    }

    @Test
    fun controllerDefensivelyCopiesProvidersAndTargets() {
        val cached = mutableListOf(target("one"))
        val provider = FakeProvider(carPlay, cached)
        val providers = mutableListOf<ConnectionDiscoveryProvider>(provider)
        val controller = ConnectionDiscoveryController(providers, Executor(Runnable::run))

        providers.clear()
        cached.clear()

        assertEquals(
            listOf("one"),
            requireNotNull(controller.snapshot(carPlay)).targets.map { it.id.value },
        )
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (requireNotNull(controller.snapshot(carPlay)).targets as MutableList)
                .add(target("mutated"))
        }
    }

    @Test
    fun closeInvalidatesLateCompletionAndDetachesObservers() {
        val worker = ManualExecutor()
        val provider = FakeProvider(carPlay, mutableListOf(target("cached")))
        val controller = ConnectionDiscoveryController(listOf(provider), worker)
        val observed = mutableListOf<ConnectionDiscoverySnapshot>()
        controller.observe { observed += it }
        controller.refresh(carPlay)
        val countBeforeClose = observed.size
        provider.discovered = ConnectionDiscoveryOutcome.Completed(listOf(target("late")))

        controller.close()
        worker.runNext()

        assertEquals(countBeforeClose, observed.size)
        assertFalse(controller.refresh(carPlay))
        assertEquals(
            ConnectionTargetSelectionResult.METHOD_NOT_REGISTERED,
            controller.select(carPlay, ConnectionTargetId("cached")),
        )
    }

    @Test
    fun duplicateProvidersAndPersistenceFailureAreTyped() {
        val provider = FakeProvider(carPlay, mutableListOf(target("one")))
        assertThrows(IllegalArgumentException::class.java) {
            ConnectionDiscoveryController(
                listOf(provider, provider),
                Executor(Runnable::run),
            )
        }
        provider.persistFailure = IllegalStateException("storage unavailable")
        val controller = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )

        assertEquals(
            ConnectionTargetSelectionResult.PERSISTENCE_FAILED,
            controller.select(carPlay, ConnectionTargetId("one")),
        )
        assertNull(requireNotNull(controller.snapshot(carPlay)).selectedTarget)
    }

    @Test
    fun rejectedWorkerEndsRefreshWithTypedFailure() {
        val provider = FakeProvider(carPlay, mutableListOf(target("one")))
        val controller = ConnectionDiscoveryController(
            listOf(provider),
            Executor { throw IllegalStateException("executor closed") },
        )

        assertTrue(controller.refresh(carPlay))

        val snapshot = requireNotNull(controller.snapshot(carPlay))
        assertFalse(snapshot.refreshing)
        assertEquals(ConnectionDiscoveryFailureKind.DISCOVERY, snapshot.failure?.kind)
        assertEquals("IllegalStateException", snapshot.failure?.code)
    }

    @Test
    fun automaticSelectionPersistenceFailureIsDistinctFromDiscoveryFailure() {
        val provider = FakeProvider(carPlay, mutableListOf(target("only"))).apply {
            persistFailure = IllegalStateException("storage unavailable")
        }
        val controller = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )

        val snapshot = requireNotNull(controller.snapshot(carPlay))

        assertNull(snapshot.selectedTarget)
        assertEquals(
            ConnectionDiscoveryFailureKind.SELECTION_PERSISTENCE,
            snapshot.failure?.kind,
        )
        assertEquals("IllegalStateException", snapshot.failure?.code)
    }

    @Test
    fun providerFailureOutcomeKeepsItsTypedCauseAndRetainedTargets() {
        val provider = FakeProvider(carPlay, mutableListOf(target("cached"))).apply {
            persistedSelection = ConnectionTargetId("cached")
            discovered = ConnectionDiscoveryOutcome.Failed(
                ConnectionDiscoveryFailure(
                    kind = ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
                    code = "bluetooth-disabled",
                ),
            )
        }
        val controller = ConnectionDiscoveryController(
            listOf(provider),
            Executor(Runnable::run),
        )

        assertTrue(controller.refresh(carPlay))
        val snapshot = requireNotNull(controller.snapshot(carPlay))

        assertEquals(listOf("cached"), snapshot.targets.map { it.id.value })
        assertEquals(ConnectionTargetId("cached"), snapshot.selectedTarget)
        assertEquals(
            ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
            snapshot.failure?.kind,
        )
    }

    private fun target(id: String) = ConnectionDiscoveryTarget(
        id = ConnectionTargetId(id),
        deviceName = id,
        origin = ConnectionTargetOrigin.PAIRED_BLUETOOTH,
    )

    private class FakeProvider(
        override val method: ConnectionMethodKey,
        private val cached: MutableList<ConnectionDiscoveryTarget>,
    ) : ConnectionDiscoveryProvider {
        var discovered: ConnectionDiscoveryOutcome =
            ConnectionDiscoveryOutcome.Completed(cached.toList())
        var persistedSelection: ConnectionTargetId? = null
        var persistFailure: Throwable? = null

        override fun cachedTargets(): List<ConnectionDiscoveryTarget> = cached

        override fun selectedTarget(): ConnectionTargetId? = persistedSelection

        override fun discover(
            isCancelled: () -> Boolean,
        ): ConnectionDiscoveryOutcome =
            if (isCancelled()) ConnectionDiscoveryOutcome.Cancelled else discovered

        override fun persistSelection(target: ConnectionTargetId?) {
            persistFailure?.let { throw it }
            persistedSelection = target
        }
    }

    private class ManualExecutor : Executor {
        private val commands = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            commands += command
        }

        fun runNext() {
            commands.removeFirst().run()
        }
    }
}
