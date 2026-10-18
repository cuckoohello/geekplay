package com.geekplay.protocol.carlife

import com.geekplay.recovery.ProjectionRecoveryChannels
import com.geekplay.recovery.ProjectionRecoveryProtocolSupport
import com.geekplay.recovery.ProjectionRecoveryValidationFailure
import com.geekplay.transport.BlockingDuplexByteStream

object CarLifeProjectionRecoverySupport : ProjectionRecoveryProtocolSupport {
    override val protocolId = CARLIFE_PROTOCOL_ID
    override val channel = ProjectionRecoveryChannels.SERIAL_PORT

    override fun validateCandidateLink(
        stream: BlockingDuplexByteStream,
    ): ProjectionRecoveryValidationFailure? =
        try {
            stream.recv(maxBytes = 1, timeoutMillis = 0)
            null
        } catch (error: Throwable) {
            if (error is Error) throw error
            ProjectionRecoveryValidationFailure(
                code = "carlife-spp-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
}
