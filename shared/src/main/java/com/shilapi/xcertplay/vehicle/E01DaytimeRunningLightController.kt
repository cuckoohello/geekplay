package com.shilapi.xcertplay.vehicle

enum class E01DaytimeRunningLightState {
    OFF,
    ON,
}

data class E01DaytimeRunningLightSnapshot(
    val state: E01DaytimeRunningLightState,
    val accState: Int?,
) {
    val canModify: Boolean
        get() = accState == ACC_ON || accState == ACC_READY

    private companion object {
        const val ACC_ON = 2
        const val ACC_READY = 4
    }
}

enum class E01DaytimeRunningLightUpdateStatus {
    APPLIED,
    ALREADY_APPLIED,
    UNAVAILABLE,
    ACC_NOT_READY,
    RPC_REJECTED,
    NOT_CONFIRMED,
}

data class E01DaytimeRunningLightUpdateResult(
    val status: E01DaytimeRunningLightUpdateStatus,
    val snapshot: E01DaytimeRunningLightSnapshot?,
)

/**
 * Controls only the original GE13 daytime-running-light preference.
 *
 * Physical lamp output remains owned by the BCM. This controller does not expose an unsupported
 * force-on mode and accepts a write only while the same ACC states used by the OEM UI are active.
 */
class E01DaytimeRunningLightController internal constructor(
    private val reader: E01RpcTransport,
    private val writer: E01RpcCommandTransport,
    private val sleep: (Long) -> Unit,
    private val verificationAttempts: Int,
) {
    constructor(
        onDiagnostic: (String) -> Unit = {},
    ) : this(
        reader = E01RpcClient(onDiagnostic),
        writer = E01RpcCommandClient(onDiagnostic),
        sleep = Thread::sleep,
        verificationAttempts = DEFAULT_VERIFICATION_ATTEMPTS,
    )

    init {
        require(verificationAttempts > 0) { "verificationAttempts must be positive" }
    }

    fun read(): E01DaytimeRunningLightSnapshot? {
        val state = readState() ?: return null
        return E01DaytimeRunningLightSnapshot(
            state = state,
            accState = readAccState(),
        )
    }

    fun update(
        target: E01DaytimeRunningLightState,
    ): E01DaytimeRunningLightUpdateResult {
        val before = read()
            ?: return E01DaytimeRunningLightUpdateResult(
                E01DaytimeRunningLightUpdateStatus.UNAVAILABLE,
                null,
            )
        if (before.state == target) {
            return E01DaytimeRunningLightUpdateResult(
                E01DaytimeRunningLightUpdateStatus.ALREADY_APPLIED,
                before,
            )
        }
        if (!before.canModify) {
            return E01DaytimeRunningLightUpdateResult(
                E01DaytimeRunningLightUpdateStatus.ACC_NOT_READY,
                before,
            )
        }

        val request = ByteArray(RPC_DATA_LENGTH).apply {
            this[0] = DAYTIME_RUNNING_LIGHT_SUBCODE
            this[1] = when (target) {
                E01DaytimeRunningLightState.OFF -> COMMAND_DISABLE
                E01DaytimeRunningLightState.ON -> COMMAND_ENABLE
            }
        }
        if (!writer.sendMessage(SET_VEHICLE_PREFERENCE_OPCODE, request)) {
            return E01DaytimeRunningLightUpdateResult(
                E01DaytimeRunningLightUpdateStatus.RPC_REJECTED,
                before,
            )
        }

        repeat(verificationAttempts) {
            sleep(VERIFICATION_DELAY_MILLIS)
            if (readState() == target) {
                return E01DaytimeRunningLightUpdateResult(
                    E01DaytimeRunningLightUpdateStatus.APPLIED,
                    before.copy(state = target),
                )
            }
        }
        return E01DaytimeRunningLightUpdateResult(
            E01DaytimeRunningLightUpdateStatus.NOT_CONFIRMED,
            before,
        )
    }

    private fun readState(): E01DaytimeRunningLightState? {
        val response = readCanGroup(DAYTIME_RUNNING_LIGHT_GROUP) ?: return null
        return when (unsigned(response[DAYTIME_RUNNING_LIGHT_STATE_INDEX])) {
            0 -> E01DaytimeRunningLightState.OFF
            1 -> E01DaytimeRunningLightState.ON
            else -> null
        }
    }

    private fun readAccState(): Int? {
        val response = readCanGroup(POWER_MODE_GROUP) ?: return null
        return unsigned(response[ACC_STATE_INDEX]).takeIf { it in 0..4 }
    }

    private fun readCanGroup(group: Byte): ByteArray? {
        val request = ByteArray(RPC_DATA_LENGTH)
        request[0] = group
        return reader.getMessage(GET_CAN_DATA_OPCODE, request)?.takeIf {
            val requiredIndex = when (group) {
                DAYTIME_RUNNING_LIGHT_GROUP -> DAYTIME_RUNNING_LIGHT_STATE_INDEX
                POWER_MODE_GROUP -> ACC_STATE_INDEX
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
        const val ACC_STATE_INDEX = 11
        const val DEFAULT_VERIFICATION_ATTEMPTS = 5
        const val VERIFICATION_DELAY_MILLIS = 150L
        const val DAYTIME_RUNNING_LIGHT_GROUP: Byte = 2
        const val POWER_MODE_GROUP: Byte = 6
        const val DAYTIME_RUNNING_LIGHT_SUBCODE: Byte = 2
        const val COMMAND_DISABLE: Byte = 1
        const val COMMAND_ENABLE: Byte = 2
    }
}
