package com.shilapi.xcertplay.vehicle

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E01DaytimeRunningLightControllerTest {
    @Test
    fun readsStateAndAccFromTheirDocumentedCanGroups() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 1)),
            accResponses = mutableListOf(accPayload(state = 4)),
        )

        val snapshot = controller(rpc).read()!!

        assertEquals(E01DaytimeRunningLightState.ON, snapshot.state)
        assertEquals(4, snapshot.accState)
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
    fun keepsValidLightStateWhenAccReadbackIsUnavailable() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
            accResponses = mutableListOf(null),
        )

        val snapshot = controller(rpc).read()!!

        assertEquals(E01DaytimeRunningLightState.OFF, snapshot.state)
        assertNull(snapshot.accState)
        assertFalse(snapshot.canModify)
    }

    @Test
    fun rejectsWritesInAccStatesZeroAndOne() {
        listOf(0, 1).forEach { accState ->
            val rpc = FakeRpc(
                daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
                accResponses = mutableListOf(accPayload(state = accState)),
            )

            val result = controller(rpc).update(E01DaytimeRunningLightState.ON)

            assertEquals(E01DaytimeRunningLightUpdateStatus.ACC_NOT_READY, result.status)
            assertEquals(accState, result.snapshot?.accState)
            assertTrue(rpc.writeRequests.isEmpty())
        }
    }

    @Test
    fun mapsEnableAndDisableCommandsInAccAndReadyStates() {
        listOf(
            UpdateCase(
                accState = 2,
                initialState = E01DaytimeRunningLightState.OFF,
                targetState = E01DaytimeRunningLightState.ON,
                expectedCommand = 2,
            ),
            UpdateCase(
                accState = 4,
                initialState = E01DaytimeRunningLightState.ON,
                targetState = E01DaytimeRunningLightState.OFF,
                expectedCommand = 1,
            ),
        ).forEach { case ->
            val sleeps = mutableListOf<Long>()
            val rpc = FakeRpc(
                daytimeRunningLightResponses = mutableListOf(
                    drlPayload(case.initialState.rawValue),
                    drlPayload(case.targetState.rawValue),
                ),
                accResponses = mutableListOf(accPayload(case.accState)),
            )

            val result = controller(rpc, sleep = sleeps::add).update(case.targetState)

            assertEquals(E01DaytimeRunningLightUpdateStatus.APPLIED, result.status)
            assertEquals(case.targetState, result.snapshot?.state)
            assertEquals(case.accState, result.snapshot?.accState)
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
    fun reportsRejectedRpcWithoutClaimingStateChanged() {
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(drlPayload(state = 0)),
            accResponses = mutableListOf(accPayload(state = 2)),
            acceptWrites = false,
        )

        val result = controller(rpc).update(E01DaytimeRunningLightState.ON)

        assertEquals(E01DaytimeRunningLightUpdateStatus.RPC_REJECTED, result.status)
        assertEquals(E01DaytimeRunningLightState.OFF, result.snapshot?.state)
        assertEquals(1, rpc.writeRequests.size)
    }

    @Test
    fun reportsUnconfirmedStateAfterAllReadbackAttempts() {
        val sleeps = mutableListOf<Long>()
        val rpc = FakeRpc(
            daytimeRunningLightResponses = mutableListOf(
                drlPayload(state = 0),
                drlPayload(state = 0),
                drlPayload(state = 0),
                drlPayload(state = 0),
            ),
            accResponses = mutableListOf(accPayload(state = 4)),
        )

        val result = controller(
            rpc = rpc,
            sleep = sleeps::add,
            verificationAttempts = 3,
        ).update(E01DaytimeRunningLightState.ON)

        assertEquals(E01DaytimeRunningLightUpdateStatus.NOT_CONFIRMED, result.status)
        assertEquals(E01DaytimeRunningLightState.OFF, result.snapshot?.state)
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

    private fun accPayload(state: Int): ByteArray =
        ByteArray(E01DaytimeRunningLightController.RPC_DATA_LENGTH).also {
            it[0] = E01DaytimeRunningLightController.POWER_MODE_GROUP
            it[E01DaytimeRunningLightController.ACC_STATE_INDEX] = state.toByte()
        }

    private val E01DaytimeRunningLightState.rawValue: Int
        get() = when (this) {
            E01DaytimeRunningLightState.OFF -> 0
            E01DaytimeRunningLightState.ON -> 1
        }

    private data class UpdateCase(
        val accState: Int,
        val initialState: E01DaytimeRunningLightState,
        val targetState: E01DaytimeRunningLightState,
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
        private val accResponses: MutableList<ByteArray?> = mutableListOf(),
        private val acceptWrites: Boolean = true,
    ) : E01RpcTransport, E01RpcCommandTransport {
        val readRequests = mutableListOf<ReadRequest>()
        val writeRequests = mutableListOf<WriteRequest>()

        override fun getMessage(opcode: Int, request: ByteArray): ByteArray? {
            val group = request[0].toInt()
            readRequests += ReadRequest(opcode, group)
            return when (group) {
                2 -> daytimeRunningLightResponses.removeFirstOrNull()
                6 -> accResponses.removeFirstOrNull()
                else -> null
            }
        }

        override fun sendMessage(opcode: Int, request: ByteArray): Boolean {
            writeRequests += WriteRequest(opcode, request.copyOf())
            return acceptWrites
        }
    }
}
