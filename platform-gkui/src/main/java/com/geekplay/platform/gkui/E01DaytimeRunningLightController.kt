package com.geekplay.platform.gkui

import android.util.Log
import com.geekplay.vehicle.lighting.DaytimeRunningLightController
import com.geekplay.vehicle.lighting.DaytimeRunningLightSnapshot
import com.geekplay.vehicle.lighting.DaytimeRunningLightState
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateResult
import com.geekplay.vehicle.lighting.DaytimeRunningLightUpdateStatus
import com.geekplay.vehicle.lighting.VehicleControlAvailability

/**
 * Controls only the original GE13 daytime-running-light preference.
 *
 * Physical lamp output remains owned by the BCM. This Adapter never exposes a force-on mode.
 */
class E01DaytimeRunningLightController internal constructor(
    private val reader: E01RpcTransport,
    private val writer: E01RpcCommandTransport,
    private val sleep: (Long) -> Unit,
    private val verificationAttempts: Int,
) : DaytimeRunningLightController {
    constructor() : this(
        reader = E01RpcClient(::logDiagnostic),
        writer = E01RpcCommandClient(::logDiagnostic),
        sleep = Thread::sleep,
        verificationAttempts = DEFAULT_VERIFICATION_ATTEMPTS,
    )

    init {
        require(verificationAttempts > 0) { "verificationAttempts must be positive" }
    }

    override fun read(): DaytimeRunningLightSnapshot? {
        val state = readState() ?: return null
        return DaytimeRunningLightSnapshot(
            state = state,
            controlAvailability = when (readPowerState()) {
                null -> VehicleControlAvailability.POWER_STATE_UNAVAILABLE
                ACC_ON, ACC_READY -> VehicleControlAvailability.AVAILABLE
                else -> VehicleControlAvailability.POWER_STATE_NOT_READY
            },
        )
    }

    override fun update(
        target: DaytimeRunningLightState,
    ): DaytimeRunningLightUpdateResult {
        val before = read()
            ?: return DaytimeRunningLightUpdateResult(
                DaytimeRunningLightUpdateStatus.UNAVAILABLE,
                null,
            )
        if (before.state == target) {
            return DaytimeRunningLightUpdateResult(
                DaytimeRunningLightUpdateStatus.ALREADY_APPLIED,
                before,
            )
        }
        if (!before.canModify) {
            return DaytimeRunningLightUpdateResult(
                DaytimeRunningLightUpdateStatus.POWER_STATE_NOT_READY,
                before,
            )
        }

        val request = ByteArray(RPC_DATA_LENGTH).apply {
            this[0] = DAYTIME_RUNNING_LIGHT_SUBCODE
            this[1] = when (target) {
                DaytimeRunningLightState.OFF -> COMMAND_DISABLE
                DaytimeRunningLightState.ON -> COMMAND_ENABLE
            }
        }
        if (!writer.sendMessage(SET_VEHICLE_PREFERENCE_OPCODE, request)) {
            return DaytimeRunningLightUpdateResult(
                DaytimeRunningLightUpdateStatus.COMMAND_REJECTED,
                before,
            )
        }

        repeat(verificationAttempts) {
            sleep(VERIFICATION_DELAY_MILLIS)
            if (readState() == target) {
                return DaytimeRunningLightUpdateResult(
                    DaytimeRunningLightUpdateStatus.APPLIED,
                    before.copy(state = target),
                )
            }
        }
        return DaytimeRunningLightUpdateResult(
            DaytimeRunningLightUpdateStatus.NOT_CONFIRMED,
            before,
        )
    }

    private fun readState(): DaytimeRunningLightState? {
        val response = readCanGroup(DAYTIME_RUNNING_LIGHT_GROUP) ?: return null
        return when (unsigned(response[DAYTIME_RUNNING_LIGHT_STATE_INDEX])) {
            0 -> DaytimeRunningLightState.OFF
            1 -> DaytimeRunningLightState.ON
            else -> null
        }
    }

    private fun readPowerState(): Int? {
        val response = readCanGroup(POWER_MODE_GROUP) ?: return null
        return unsigned(response[POWER_STATE_INDEX]).takeIf { it in 0..4 }
    }

    private fun readCanGroup(group: Byte): ByteArray? {
        val request = ByteArray(RPC_DATA_LENGTH)
        request[0] = group
        return reader.getMessage(GET_CAN_DATA_OPCODE, request)?.takeIf {
            val requiredIndex = when (group) {
                DAYTIME_RUNNING_LIGHT_GROUP -> DAYTIME_RUNNING_LIGHT_STATE_INDEX
                POWER_MODE_GROUP -> POWER_STATE_INDEX
                else -> return null
            }
            it.size > requiredIndex && it[0] == group
        }
    }

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    internal companion object {
        const val GET_CAN_DATA_OPCODE = 1881
        const val SET_VEHICLE_PREFERENCE_OPCODE = 1884
        const val RPC_DATA_LENGTH = 25
        const val DAYTIME_RUNNING_LIGHT_STATE_INDEX = 15
        const val POWER_STATE_INDEX = 11
        const val DEFAULT_VERIFICATION_ATTEMPTS = 5
        const val VERIFICATION_DELAY_MILLIS = 150L
        const val DAYTIME_RUNNING_LIGHT_GROUP: Byte = 2
        const val POWER_MODE_GROUP: Byte = 6
        const val DAYTIME_RUNNING_LIGHT_SUBCODE: Byte = 2
        const val COMMAND_DISABLE: Byte = 1
        const val COMMAND_ENABLE: Byte = 2

        private const val ACC_ON = 2
        private const val ACC_READY = 4
        private const val TAG = "E01DaytimeLight"

        private fun logDiagnostic(message: String) {
            Log.i(TAG, message)
        }
    }
}
