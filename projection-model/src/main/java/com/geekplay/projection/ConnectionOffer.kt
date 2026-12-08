package com.geekplay.projection

/** Stable protocol identity; adding a protocol does not change a central enum. */
@JvmInline
value class ProtocolId(val value: String) {
    init {
        require(value.matches(Regex("[a-z][a-z0-9-]*"))) { "Invalid protocol ID" }
    }
}

@JvmInline
value class ConnectionMethodId(val value: String) {
    init {
        require(value.matches(Regex("[a-z][a-z0-9-]*"))) { "Invalid connection method ID" }
    }
}

/** Opaque, method-scoped identity. The domain never interprets this as a MAC or IP address. */
@JvmInline
value class ConnectionTargetId(val value: String) {
    init {
        require(value.isNotBlank() && value == value.trim())
    }
}

data class ConnectionMethodKey(
    val protocol: ProtocolId,
    val method: ConnectionMethodId,
)

/**
 * Who initiates the connection, not how packets are transported.
 * A Wi-Fi group can support either an active bootstrap or passive phone discovery.
 */
enum class ConnectionInitiation {
    SELECT_DEVICE,
    WAIT_FOR_PHONE,
    USB_ATTACH,
}

sealed interface ConnectionAvailability {
    data object Available : ConnectionAvailability
    data class Unavailable(val reasonCode: String) : ConnectionAvailability {
        init {
            require(reasonCode.isNotBlank())
        }
    }
}

/** Snapshot supplied by a protocol integration, not a command or a resource lease. */
class ConnectionOffer(
    val key: ConnectionMethodKey,
    val initiation: ConnectionInitiation,
    val availability: ConnectionAvailability,
    targets: Set<ConnectionTargetId> = emptySet(),
) {
    val targets: Set<ConnectionTargetId> = targets.toSet()
}

sealed interface ConnectionStart {
    val method: ConnectionMethodKey

    data class ConnectDevice(
        override val method: ConnectionMethodKey,
        val target: ConnectionTargetId,
    ) : ConnectionStart

    /** No target is carried: passive discovery must not pretend to dial a selected phone. */
    data class WaitForPhone(override val method: ConnectionMethodKey) : ConnectionStart
}

enum class ConnectionStartRejection {
    RESOURCES_OWNED,
    UNAVAILABLE,
    DEVICE_REQUIRED,
    DEVICE_NOT_OFFERED,
    USB_ATTACH_REQUIRED,
}

/** Stable, localized-by-the-host reason why projection cannot continue without the driver. */
enum class RequiredUserAction {
    UNLOCK_PHONE,
    ENABLE_BLUETOOTH,
    ENABLE_WIFI,
    GRANT_PERMISSION,
    CONNECT_CABLE,
    OPEN_PHONE_APP,
    ACCEPT_ON_PHONE,
    SELECT_DEVICE,
    RETRY,
    RESTART_APP,

    /**
     * The head unit's own projection controller needs repair before this connection can work.
     * Hosts that register no controller-maintenance backend never surface this action.
     */
    REPAIR_PROJECTION_CONTROLLER,
}

enum class ProjectionProblemCategory {
    DEVICE,
    PERMISSION,
    NETWORK,
    AUTHENTICATION,
    PROTOCOL,
    MEDIA,
    PLATFORM,
    UNKNOWN,
}

/**
 * User semantic failure. [diagnosticCode] is stable diagnostic data, never display copy.
 */
data class ProjectionProblem(
    val protocolId: ProtocolId,
    val category: ProjectionProblemCategory,
    val diagnosticCode: String,
    val requiredAction: RequiredUserAction? = null,
    val retryable: Boolean,
) {
    init {
        require(diagnosticCode.matches(Regex("[a-z][a-z0-9-]*(\\.[a-z0-9-]+)*"))) {
            "Invalid projection diagnostic code"
        }
        require(!diagnosticCode.startsWith("${protocolId.value}.")) {
            "Projection diagnostic codes are already namespaced by protocolId"
        }
    }
}

sealed interface ConnectionStartDecision {
    data class Ready(val command: ConnectionStart) : ConnectionStartDecision
    data class Rejected(val reason: ConnectionStartRejection) : ConnectionStartDecision
}

/**
 * Shared by presentation and application command validation.
 * The application must re-evaluate the offer against live state before acquiring its lease;
 * a previously enabled button is never authorization to connect.
 */
object ConnectionStartPolicy {
    fun evaluate(
        offer: ConnectionOffer,
        selectedTarget: ConnectionTargetId?,
        resourcesOwned: Boolean,
    ): ConnectionStartDecision {
        if (resourcesOwned) return reject(ConnectionStartRejection.RESOURCES_OWNED)
        if (offer.availability !is ConnectionAvailability.Available) {
            return reject(ConnectionStartRejection.UNAVAILABLE)
        }
        return when (offer.initiation) {
            ConnectionInitiation.SELECT_DEVICE -> {
                if (selectedTarget == null) return reject(ConnectionStartRejection.DEVICE_REQUIRED)
                if (selectedTarget !in offer.targets) {
                    return reject(ConnectionStartRejection.DEVICE_NOT_OFFERED)
                }
                ConnectionStartDecision.Ready(ConnectionStart.ConnectDevice(offer.key, selectedTarget))
            }
            ConnectionInitiation.WAIT_FOR_PHONE ->
                ConnectionStartDecision.Ready(ConnectionStart.WaitForPhone(offer.key))
            ConnectionInitiation.USB_ATTACH ->
                reject(ConnectionStartRejection.USB_ATTACH_REQUIRED)
        }
    }

    private fun reject(reason: ConnectionStartRejection) = ConnectionStartDecision.Rejected(reason)
}
