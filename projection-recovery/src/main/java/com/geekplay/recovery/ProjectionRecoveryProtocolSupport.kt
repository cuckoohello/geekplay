package com.geekplay.recovery

import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.util.Collections

@JvmInline
value class ProjectionRecoveryChannelId(val value: String) {
    init {
        require(value.matches(Regex("[a-z][a-z0-9-]*"))) {
            "Invalid projection recovery channel ID"
        }
    }
}

object ProjectionRecoveryChannels {
    val ACCESSORY_CONTROL = ProjectionRecoveryChannelId("accessory-control")
    val SERIAL_PORT = ProjectionRecoveryChannelId("serial-port")
}

data class ProjectionRecoveryValidationFailure(
    val code: String,
    val detail: String,
) {
    init {
        require(code.isNotBlank())
        require(detail.isNotBlank())
    }
}

/**
 * Protocol-owned hooks required by a physical projection-controller recovery backend.
 *
 * The platform backend owns firmware replacement, privileged services and physical transport. A
 * protocol vertical owns any credentials and wire handshake needed to prove that the replacement
 * controller can carry that protocol. New protocols therefore register support without adding a
 * protocol branch to the OEM platform module.
 */
interface ProjectionRecoveryProtocolSupport {
    val protocolId: ProtocolId
    val channel: ProjectionRecoveryChannelId

    fun preflight(): ProjectionRecoveryValidationFailure? = null

    /**
     * Validates one platform-owned temporary stream.
     *
     * The platform closes the stream after this call. Implementations may establish and close
     * richer protocol sessions, but must not retain the stream.
     */
    fun validateCandidateLink(
        stream: BlockingDuplexByteStream,
    ): ProjectionRecoveryValidationFailure?
}

class ProjectionRecoveryProtocolSupportCatalog(
    supports: List<ProjectionRecoveryProtocolSupport>,
) {
    val supports: List<ProjectionRecoveryProtocolSupport> =
        Collections.unmodifiableList(ArrayList(supports))
    private val byProtocol = this.supports.associateBy { it.protocolId }

    init {
        require(byProtocol.size == this.supports.size) {
            "Duplicate projection recovery protocol support"
        }
    }

    fun find(protocolId: ProtocolId): ProjectionRecoveryProtocolSupport? =
        byProtocol[protocolId]

    fun require(protocolId: ProtocolId): ProjectionRecoveryProtocolSupport =
        requireNotNull(find(protocolId)) {
            "No recovery support is registered for ${protocolId.value}"
        }

    companion object {
        val EMPTY = ProjectionRecoveryProtocolSupportCatalog(emptyList())
    }
}
