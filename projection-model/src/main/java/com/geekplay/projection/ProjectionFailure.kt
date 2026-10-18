package com.geekplay.projection

/**
 * Open identifier for runtime evidence that contributed to a projection failure.
 *
 * Platform modules own concrete identifiers. The projection model only carries the evidence
 * across protocol, application and recovery boundaries.
 */
@JvmInline
value class ProjectionRuntimeBackendId(val value: String) {
    init {
        require(value.isNotBlank()) { "Projection runtime backend id must not be blank" }
    }
}

/**
 * Coarse failure point used by product-level recovery policy.
 *
 * Protocol verticals retain their detailed failure taxonomies and compile only the small semantic
 * subset needed by application recovery.
 */
enum class ProjectionControllerFailurePoint {
    TRANSPORT_CONNECT,
    PROTOCOL_READY,
    OTHER,
}

data class ProjectionControllerFailure(
    val connectionMethod: ConnectionMethodKey,
    val point: ProjectionControllerFailurePoint,
    val runtimeBackendId: ProjectionRuntimeBackendId?,
    val code: String,
) {
    val protocol: ProtocolId
        get() = connectionMethod.protocol

    init {
        require(code.isNotBlank()) { "Projection controller failure code must not be blank" }
    }
}
