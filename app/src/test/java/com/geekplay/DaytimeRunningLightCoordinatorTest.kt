package com.geekplay

import com.geekplay.ui.host.HostDaytimeRunningLightStatus
import com.geekplay.vehicle.lighting.DaytimeRunningLightController
import com.geekplay.vehicle.lighting.DaytimeRunningLightSnapshot
import com.geekplay.vehicle.lighting.DaytimeRunningLightState
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateResult
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateStatus
import com.geekplay.vehicle.lighting.VehicleControlAvailability
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaytimeRunningLightCoordinatorTest {
    @Test
    fun unsupportedProfileRejectsCommandsWithoutStartingWork() {
        val worker = QueuedExecutor()
        val coordinator = coordinator(controller = null, worker = worker)

        assertEquals(
            DaytimeRunningLightControlState.Unsupported,
            coordinator.state,
        )
        assertEquals(
            DaytimeRunningLightCommandResult.UNSUPPORTED,
            coordinator.refresh(),
        )
        assertEquals(
            DaytimeRunningLightCommandResult.UNSUPPORTED,
            coordinator.setEnabled(true),
        )
        assertTrue(worker.isEmpty)
    }

    @Test
    fun refreshIsSerializedAndPublishesTheReadSnapshot() {
        val worker = QueuedExecutor()
        val snapshot = snapshot(
            state = DaytimeRunningLightState.OFF,
            availability = VehicleControlAvailability.AVAILABLE,
        )
        val controller = FakeController(reads = ArrayDeque(listOf(snapshot)))
        val coordinator = coordinator(controller, worker)
        val states = mutableListOf<DaytimeRunningLightControlState>()
        val observation = coordinator.observe(states::add)

        assertEquals(
            DaytimeRunningLightCommandResult.ACCEPTED,
            coordinator.refresh(),
        )
        assertEquals(
            DaytimeRunningLightCommandResult.BUSY,
            coordinator.refresh(),
        )
        assertEquals(
            DaytimeRunningLightControlState.Loading(previous = null),
            coordinator.state,
        )

        worker.runNext()

        assertEquals(DaytimeRunningLightControlState.Ready(snapshot), coordinator.state)
        assertEquals(
            listOf(
                DaytimeRunningLightControlState.Loading(previous = null),
                DaytimeRunningLightControlState.Loading(previous = null),
                DaytimeRunningLightControlState.Ready(snapshot),
            ),
            states,
        )
        observation.close()
    }

    @Test
    fun updateUsesTheLatestSnapshotAndConfirmsTheResultBeforeEnablingUi() {
        val worker = QueuedExecutor()
        val initial = snapshot(
            state = DaytimeRunningLightState.OFF,
            availability = VehicleControlAvailability.AVAILABLE,
        )
        val applied = initial.copy(state = DaytimeRunningLightState.ON)
        val controller = FakeController(
            reads = ArrayDeque(listOf(initial)),
            updates = ArrayDeque(
                listOf(
                    DaytimeRunningLightUpdateResult(
                        status = DaytimeRunningLightUpdateStatus.APPLIED,
                        snapshot = applied,
                    ),
                ),
            ),
        )
        val coordinator = coordinator(controller, worker)
        coordinator.refresh()
        worker.runNext()

        assertEquals(
            DaytimeRunningLightCommandResult.ACCEPTED,
            coordinator.setEnabled(true),
        )
        assertEquals(
            DaytimeRunningLightControlState.Updating(
                snapshot = initial,
                target = DaytimeRunningLightState.ON,
            ),
            coordinator.state,
        )
        assertEquals(
            DaytimeRunningLightCommandResult.BUSY,
            coordinator.setEnabled(false),
        )

        worker.runNext()

        assertEquals(listOf(DaytimeRunningLightState.ON), controller.targets)
        assertEquals(DaytimeRunningLightControlState.Ready(applied), coordinator.state)
        assertTrue(coordinator.state.toHostUiState().enabled)
        assertTrue(coordinator.state.toHostUiState().checked)
    }

    @Test
    fun powerGateReturnsTypedFailuresWithoutCallingTheController() {
        val worker = QueuedExecutor()
        val controller = FakeController(
            reads = ArrayDeque(
                listOf(
                    snapshot(
                        state = DaytimeRunningLightState.OFF,
                        availability = VehicleControlAvailability.POWER_STATE_NOT_READY,
                    ),
                ),
            ),
        )
        val coordinator = coordinator(controller, worker)
        coordinator.refresh()
        worker.runNext()

        assertEquals(
            DaytimeRunningLightCommandResult.POWER_STATE_NOT_READY,
            coordinator.setEnabled(true),
        )
        assertTrue(controller.targets.isEmpty())
        assertFalse(coordinator.state.toHostUiState().enabled)
        assertEquals(
            HostDaytimeRunningLightStatus.POWER_STATE_NOT_READY,
            coordinator.state.toHostUiState().status,
        )
    }

    @Test
    fun rejectedAndUnconfirmedWritesRemainTypedAndRetryable() {
        val failures = listOf(
            DaytimeRunningLightUpdateStatus.COMMAND_REJECTED to
                HostDaytimeRunningLightStatus.COMMAND_REJECTED,
            DaytimeRunningLightUpdateStatus.NOT_CONFIRMED to
                HostDaytimeRunningLightStatus.NOT_CONFIRMED,
        )
        failures.forEach { (updateStatus, uiStatus) ->
            val worker = QueuedExecutor()
            val initial = snapshot(
                state = DaytimeRunningLightState.OFF,
                availability = VehicleControlAvailability.AVAILABLE,
            )
            val controller = FakeController(
                reads = ArrayDeque(listOf(initial)),
                updates = ArrayDeque(
                    listOf(
                        DaytimeRunningLightUpdateResult(updateStatus, initial),
                    ),
                ),
            )
            val coordinator = coordinator(controller, worker)
            coordinator.refresh()
            worker.runNext()
            coordinator.setEnabled(true)
            worker.runNext()

            assertEquals(uiStatus, coordinator.state.toHostUiState().status)
            assertTrue(coordinator.state.toHostUiState().enabled)
        }
    }

    @Test
    fun closedObserversDoNotReceiveQueuedOrCompletedCallbacks() {
        val worker = QueuedExecutor()
        val callbacks = QueuedExecutor()
        var workerClosed = false
        val coordinator = DaytimeRunningLightCoordinator(
            controller = FakeController(
                reads = ArrayDeque(
                    listOf(
                        snapshot(
                            DaytimeRunningLightState.ON,
                            VehicleControlAvailability.AVAILABLE,
                        ),
                    ),
                ),
            ),
            workerExecutor = worker,
            callbackExecutor = callbacks,
            closeWorker = { workerClosed = true },
        )
        val states = mutableListOf<DaytimeRunningLightControlState>()
        val observation = coordinator.observe(states::add)
        observation.close()
        callbacks.runAll()

        coordinator.refresh()
        worker.runNext()
        callbacks.runAll()
        coordinator.close()

        assertTrue(states.isEmpty())
        assertTrue(workerClosed)
        assertEquals(
            DaytimeRunningLightCommandResult.CLOSED,
            coordinator.refresh(),
        )
    }

    private fun coordinator(
        controller: DaytimeRunningLightController?,
        worker: Executor,
    ): DaytimeRunningLightCoordinator =
        DaytimeRunningLightCoordinator(
            controller = controller,
            workerExecutor = worker,
            callbackExecutor = Executor(Runnable::run),
        )

    private fun snapshot(
        state: DaytimeRunningLightState,
        availability: VehicleControlAvailability,
    ): DaytimeRunningLightSnapshot =
        DaytimeRunningLightSnapshot(
            state = state,
            controlAvailability = availability,
        )

    private class QueuedExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()

        val isEmpty: Boolean
            get() = tasks.isEmpty()

        override fun execute(command: Runnable) {
            tasks += command
        }

        fun runNext() {
            tasks.removeFirst().run()
        }

        fun runAll() {
            while (tasks.isNotEmpty()) runNext()
        }
    }

    private class FakeController(
        private val reads: ArrayDeque<DaytimeRunningLightSnapshot?> = ArrayDeque(),
        private val updates: ArrayDeque<DaytimeRunningLightUpdateResult> = ArrayDeque(),
    ) : DaytimeRunningLightController {
        val targets = mutableListOf<DaytimeRunningLightState>()

        override fun read(): DaytimeRunningLightSnapshot? =
            if (reads.isEmpty()) null else reads.removeFirst()

        override fun update(
            target: DaytimeRunningLightState,
        ): DaytimeRunningLightUpdateResult {
            targets += target
            return updates.removeFirst()
        }
    }
}
