package com.geekplay.maintenance

import com.geekplay.projection.ProtocolId
import com.geekplay.transport.BlockingDuplexByteStream
import java.util.Collections

@JvmInline
value class ProjectionControllerChannelId(val value: String) {
    init {
        require(value.matches(Regex("[a-z][a-z0-9-]*"))) {
            "Invalid projection controller channel ID"
        }
    }
}

object ProjectionControllerChannels {
    val ACCESSORY_CONTROL = ProjectionControllerChannelId("accessory-control")
    val SERIAL_PORT = ProjectionControllerChannelId("serial-port")
}

data class ProjectionControllerValidationFailure(
    val code: String,
    val detail: String,
) {
    init {
        require(code.isNotBlank())
        require(detail.isNotBlank())
    }
}

/**
 * Protocol-owned hooks required by a physical projection-controller maintenance backend.
 *
 * The platform backend owns firmware replacement, privileged services and physical transport. A
 * protocol vertical owns any credentials and wire handshake needed to prove that the replacement
 * controller can carry that protocol. New protocols therefore register support without adding a
 * protocol branch to the OEM platform module.
 */
interface ProjectionControllerProtocolSupport {
    val protocolId: ProtocolId
    val channel: ProjectionControllerChannelId

    fun preflight(): ProjectionControllerValidationFailure? = null

    /**
     * Validates one platform-owned temporary stream.
     *
     * The platform closes the stream after this call. Implementations may establish and close
     * richer protocol sessions, but must not retain the stream.
     */
    fun validateCandidateLink(
        stream: BlockingDuplexByteStream,
    ): ProjectionControllerValidationFailure?
}

class ProjectionControllerProtocolSupportCatalog(
    supports: List<ProjectionControllerProtocolSupport>,
) {
    val supports: List<ProjectionControllerProtocolSupport> =
        Collections.unmodifiableList(ArrayList(supports))
    private val byProtocol = this.supports.associateBy { it.protocolId }

    init {
        require(byProtocol.size == this.supports.size) {
            "Duplicate projection controller protocol support"
        }
    }

    fun find(protocolId: ProtocolId): ProjectionControllerProtocolSupport? =
        byProtocol[protocolId]

    fun require(protocolId: ProtocolId): ProjectionControllerProtocolSupport =
        requireNotNull(find(protocolId)) {
            "No controller maintenance support is registered for ${protocolId.value}"
        }

    companion object {
        val EMPTY = ProjectionControllerProtocolSupportCatalog(emptyList())
    }
}
