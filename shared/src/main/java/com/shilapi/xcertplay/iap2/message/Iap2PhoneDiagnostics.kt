package com.shilapi.xcertplay.iap2.message

import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.iap2.wire.Iap2ParameterList
import java.util.Locale

enum class Iap2PhoneDiagnosticKind {
    CALL_STATE,
    COMMUNICATIONS,
}

/**
 * Values verified against com.autochips.carplayapp's native callback and Java status table.
 * Direction remains raw because the reference implementation logs it without naming its values.
 */
enum class Iap2CallState(val wireValue: Int) {
    DISCONNECTED(0),
    DIALING(1),
    INCOMING(2),
    DISCONNECTING(3),
    ACTIVE(4),
    HELD(5),
    ENDED(6),
    UNKNOWN(-1),
    ;

    companion object {
        fun fromWire(value: Int): Iap2CallState =
            entries.firstOrNull { it.wireValue == value } ?: UNKNOWN
    }
}

/** Privacy-safe observation. Remote identifiers and display names are never decoded or retained. */
data class Iap2PhoneDiagnosticEvent(
    val kind: Iap2PhoneDiagnosticKind,
    val messageId: Int,
    val payloadBytes: Int,
    val parameterShape: String,
    val callState: Iap2CallState? = null,
    val callStateRaw: Int? = null,
    val directionRaw: Int? = null,
    val remoteIdentifierPresent: Boolean = false,
    val displayNamePresent: Boolean = false,
    val malformed: Boolean = false,
) {
    fun safeSummary(): String = buildString {
        append(
            when (kind) {
                Iap2PhoneDiagnosticKind.CALL_STATE -> "call-state"
                Iap2PhoneDiagnosticKind.COMMUNICATIONS -> "communications"
            },
        )
        append(" message=0x")
        append(messageId.toString(16).padStart(4, '0'))
        append(" bytes=")
        append(payloadBytes)
        append(" params=")
        append(parameterShape)
        if (kind == Iap2PhoneDiagnosticKind.CALL_STATE) {
            append(" status=")
            append(callState?.name?.lowercase(Locale.ROOT) ?: "missing")
            append("(")
            append(callStateRaw ?: "-")
            append(") direction=")
            append(directionRaw ?: "-")
            append(" remoteIdPresent=")
            append(remoteIdentifierPresent)
            append(" displayNamePresent=")
            append(displayNamePresent)
        }
        if (malformed) append(" malformed=true")
    }
}

object Iap2PhoneDiagnostics {
    const val CALL_STATE_UPDATE = 0x4155
    const val COMMUNICATIONS_UPDATE = 0x4158

    fun decode(frame: Iap2Frame): Iap2PhoneDiagnosticEvent? {
        val kind = when (frame.messageId) {
            CALL_STATE_UPDATE -> Iap2PhoneDiagnosticKind.CALL_STATE
            COMMUNICATIONS_UPDATE -> Iap2PhoneDiagnosticKind.COMMUNICATIONS
            else -> return null
        }
        val parameters = try {
            Iap2ParameterList.parse(frame.payload)
        } catch (_: Exception) {
            return Iap2PhoneDiagnosticEvent(
                kind = kind,
                messageId = frame.messageId,
                payloadBytes = frame.payload.size,
                parameterShape = "malformed",
                malformed = true,
            )
        }
        val allParameters = parameters.asList()
        val shape = allParameters.take(MAX_REPORTED_PARAMETERS).joinToString(",") { parameter ->
            "${parameter.id}:${parameter.payload.size}B"
        }.let { visible ->
            when {
                allParameters.isEmpty() -> "empty"
                allParameters.size > MAX_REPORTED_PARAMETERS ->
                    "$visible,+${allParameters.size - MAX_REPORTED_PARAMETERS}"
                else -> visible
            }
        }
        if (kind == Iap2PhoneDiagnosticKind.COMMUNICATIONS) {
            return Iap2PhoneDiagnosticEvent(
                kind = kind,
                messageId = frame.messageId,
                payloadBytes = frame.payload.size,
                parameterShape = shape,
            )
        }

        val status = parameters.first(CALL_STATUS)?.payload?.singleUnsignedOrNull()
        val direction = parameters.first(CALL_DIRECTION)?.payload?.singleUnsignedOrNull()
        return Iap2PhoneDiagnosticEvent(
            kind = kind,
            messageId = frame.messageId,
            payloadBytes = frame.payload.size,
            parameterShape = shape,
            callState = status?.let(Iap2CallState::fromWire),
            callStateRaw = status,
            directionRaw = direction,
            remoteIdentifierPresent = parameters.has(REMOTE_IDENTIFIER),
            displayNamePresent = parameters.has(DISPLAY_NAME),
        )
    }

    private fun ByteArray.singleUnsignedOrNull(): Int? =
        singleOrNull()?.toInt()?.and(0xff)

    private const val REMOTE_IDENTIFIER = 0
    private const val DISPLAY_NAME = 1
    private const val CALL_STATUS = 2
    private const val CALL_DIRECTION = 3
    private const val MAX_REPORTED_PARAMETERS = 24
}
