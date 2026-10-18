package com.geekplay

import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsProvider
import com.geekplay.vehicle.diagnostics.HeadUnitDiagnosticsSnapshot
import com.geekplay.vehicle.diagnostics.HeadUnitServiceState
import com.geekplay.vehicle.diagnostics.HeadUnitSocketObservation
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitDiagnosticsCoordinatorTest {
    @Test
    fun serializesRefreshAndPublishesOneSharedSnapshot() {
        val worker = ManualExecutor()
        var collections = 0
        val expected = snapshot()
        val coordinator = HeadUnitDiagnosticsCoordinator(
            provider = HeadUnitDiagnosticsProvider {
                collections += 1
                expected
            },
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )
        val states = mutableListOf<HeadUnitDiagnosticsState>()
        coordinator.observe(states::add)

        assertTrue(coordinator.refresh())
        assertFalse(coordinator.refresh())
        assertTrue(states.last().loading)
        worker.runNext()

        assertEquals(1, collections)
        assertFalse(states.last().loading)
        assertFalse(states.last().failed)
        assertEquals(expected, states.last().snapshot)
    }

    @Test
    fun failureKeepsTheLastVerifiedSnapshot() {
        val worker = ManualExecutor()
        var fail = false
        val expected = snapshot()
        val coordinator = HeadUnitDiagnosticsCoordinator(
            provider = HeadUnitDiagnosticsProvider {
                if (fail) error("unavailable")
                expected
            },
            worker = worker,
            callbackExecutor = Executor(Runnable::run),
        )

        assertTrue(coordinator.refresh())
        worker.runNext()
        fail = true
        assertTrue(coordinator.refresh())
        worker.runNext()

        assertTrue(coordinator.snapshot().failed)
        assertEquals(expected, coordinator.snapshot().snapshot)
    }

    @Test
    fun unavailableProviderNeverStartsWork() {
        val coordinator = HeadUnitDiagnosticsCoordinator(
            provider = null,
            worker = Executor(Runnable::run),
            callbackExecutor = Executor(Runnable::run),
        )

        assertFalse(coordinator.snapshot().supported)
        assertFalse(coordinator.refresh())
    }

    private class ManualExecutor : Executor {
        private val work = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            work += command
        }

        fun runNext() = work.removeFirst().run()
    }

    private fun snapshot() = HeadUnitDiagnosticsSnapshot(
        projectionControllerService = HeadUnitServiceState.RUNNING,
        secondaryBluetoothService = HeadUnitServiceState.STOPPED,
        bluetoothStack = "test",
        projectionControllerSocket = HeadUnitSocketObservation(
            present = true,
            listening = true,
        ),
    )
}
