package com.geekplay.platform.gkui

import com.geekplay.vehicle.lighting.DaytimeRunningLightState
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateStatus
import com.geekplay.vehicle.lighting.VehicleControlAvailability
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E01DaytimeRunningLightControllerTest {
    @Test
    fun readsStateAndPowerAvailabilityFromTheirCanGroups() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 1)),
            powerResponses = mutableListOf(powerPayload(state = 4)),
        )

        val snapshot = controller(rpc).read()!!

        assertEquals(DaytimeRunningLightState.ON, snapshot.state)
        assertEquals(VehicleControlAvailability.AVAILABLE, snapshot.controlAvailability)
        assertTrue(snapshot.canModify)
        assertEquals(
            listOf(
                ReadRequest(1881, 2),
                ReadRequest(1881, 6),
            ),
            rpc.readRequests,
        )
    }

    @Test
    fun rejectsInvalidDaytimeRunningLightReadback() {
        val invalidState = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 2)),
        )
        val mismatchedGroup = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(
                drlPayload(state = 1).also { it[0] = 3 },
            ),
        )
        val shortPayload = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(ByteArray(15).also { it[0] = 2 }),
        )

        assertNull(controller(invalidState).read())
        assertNull(controller(mismatchedGroup).read())
        assertNull(controller(shortPayload).read())
    }

    @Test
    fun keepsLightStateWhenPowerReadbackIsUnavailable() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
            powerResponses = mutableListOf(null),
        )

        val snapshot = controller(rpc).read()!!

        assertEquals(DaytimeRunningLightState.OFF, snapshot.state)
        assertEquals(
            VehicleControlAvailability.POWER_STATE_UNAVAILABLE,
            snapshot.controlAvailability,
        )
        assertFalse(snapshot.canModify)
    }

    @Test
    fun rejectsWritesOutsideProvenPowerStates() {
        listOf(0, 1, 3).forEach { powerState ->
            val rpc = FakeRpc(
                daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
                powerResponses = mutableListOf(powerPayload(state = powerState)),
            )

            val result = controller(rpc).update(DaytimeRunningLightState.ON)

            assertEquals(
                DaytimeRunningLightUpdateStatus.POWER_STATE_NOT_READY,
                result.status,
            )
            assertEquals(
                VehicleControlAvailability.POWER_STATE_NOT_READY,
                result.snapshot?.controlAvailability,
            )
            assertTrue(rpc.writeRequests.isEmpty())
        }
    }

    @Test
    fun mapsEnableAndDisableCommandsInProvenPowerStates() {
        listOf(
            UpdateCase(
                powerState = 2,
                initialState = DaytimeRunningLightState.OFF,
                targetState = DaytimeRunningLightState.ON,
                expectedCommand = 2,
            ),
            UpdateCase(
                powerState = 4,
                initialState = DaytimeRunningLightState.ON,
                targetState = DaytimeRunningLightState.OFF,
                expectedCommand = 1,
            ),
        ).forEach { case ->
            val sleeps = mutableListOf<Long>()
            val rpc = FakeRpc(
                daytimeRunningLightResponses = mutableListOf(
                    drlPayload(case.initialState.rawValue),
                    drlPayload(case.targetState.rawValue),
                ),
                powerResponses = mutableListOf(powerPayload(case.powerState)),
            )

            val result = controller(rpc, sleep = sleeps::add).update(case.targetState)

            assertEquals(DaytimeRunningLightUpdateStatus.APPLIED, result.status)
            assertEquals(case.targetState, result.snapshot?.state)
            assertEquals(VehicleControlAvailability.AVAILABLE, result.snapshot?.controlAvailability)
            assertEquals(1, rpc.writeRequests.size)
            assertEquals(1884, rpc.writeRequests.single().opcode)
            assertEquals(25, rpc.writeRequests.single().payload.size)
            assertEquals(2, rpc.writeRequests.single().payload[0].toInt())
            assertEquals(case.expectedCommand, rpc.writeRequests.single().payload[1].toInt())
            assertArrayEquals(
                ByteArray(23),
                rpc.writeRequests.single().payload.copyOfRange(2, 25),
            )
            assertEquals(listOf(150L), sleeps)
        }
    }

    @Test
    fun reportsRejectedCommandWithoutClaimingStateChanged() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
            powerResponses = mutableListOf(powerPayload(state = 2)),
            acceptWrites = false,
        )

        val result = controller(rpc).update(DaytimeRunningLightState.ON)

        assertEquals(DaytimeRunningLightUpdateStatus.COMMAND_REJECTED, result.status)
        assertEquals(DaytimeRunningLightState.OFF, result.snapshot?.state)
        assertEquals(1, rpc.writeRequests.size)
    }

    @Test
    fun reportsUnconfirmedStateAfterEveryReadbackAttempt() {
        val sleeps = mutableListOf<Long>()
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(
                drlPayload(state = 0),
                drlPayload(state = 0),
                drlPayload(state = 0),
                drlPayload(state = 0),
            ),
            powerResponses = mutableListOf(powerPayload(state = 4)),
        )

        val result = controller(
            rpc = rpc,
            sleep = sleeps::add,
            verificationAttempts = 3,
        ).update(DaytimeRunningLightState.ON)

        assertEquals(DaytimeRunningLightUpdateStatus.NOT_CONFIRMED, result.status)
        assertEquals(DaytimeRunningLightState.OFF, result.snapshot?.state)
        assertEquals(listOf(150L, 150L, 150L), sleeps)
    }

    private fun controller(
        rpc: FakeRpc,
        sleep: (Long) -> Unit = {},
        verificationAttempts: Int = 1,
    ) = E01DaytimeRunningLightController(
        reader = rpc,
        writer = rpc,
        sleep = sleep,
        verificationAttempts = verificationAttempts,
    )

    private fun drlPayload(state: Int): ByteArray =
        ByteArray(E01DaytimeRunningLightController.RPC_DATA_LENGTH).also {
            it[0] = E01DaytimeRunningLightController.DAYTIME_RUNNING_LIGHT_GROUP
            it[E01DaytimeRunningLightController.DAYTIME_RUNNING_LIGHT_STATE_INDEX] =
                state.toByte()
        }

    private fun powerPayload(state: Int): ByteArray =
        ByteArray(E01DaytimeRunningLightController.RPC_DATA_LENGTH).also {
            it[0] = E01DaytimeRunningLightController.POWER_MODE_GROUP
            it[E01DaytimeRunningLightController.POWER_STATE_INDEX] = state.toByte()
        }

    private val DaytimeRunningLightState.rawValue: Int
        get() = when (this) {
            DaytimeRunningLightState.OFF -> 0
            DaytimeRunningLightState.ON -> 1
        }

    private data class UpdateCase(
        val powerState: Int,
        val initialState: DaytimeRunningLightState,
        val targetState: DaytimeRunningLightState,
        val expectedCommand: Int,
    )

    private data class ReadRequest(
        val opcode: Int,
        val group: Int,
    )

    private data class WriteRequest(
        val opcode: Int,
        val payload: ByteArray,
    )

    private class FakeRpc(
        private val daytimeRunningLightResponses: MutableList<ByteArray?>,
        private val powerResponses: MutableList<ByteArray?> = mutableListOf(),
        private val acceptWrites: Boolean = true,
    ) : E01RpcTransport, E01RpcCommandTransport {
        val readRequests = mutableListOf<ReadRequest>()
        val writeRequests = mutableListOf<WriteRequest>()

        override fun getMessage(opcode: Int, request: ByteArray): ByteArray? {
            val group = request[0].toInt()
            readRequests += ReadRequest(opcode, group)
            return when (group) {
                2 -> daytimeRunningLightResponses.removeFirstOrNull()
                6 -> powerResponses.removeFirstOrNull()
                else -> null
            }
        }

        override fun sendMessage(opcode: Int, request: ByteArray): Boolean {
            writeRequests += WriteRequest(opcode, request.copyOf())
            return acceptWrites
        }
    }
}
