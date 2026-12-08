package com.geekplay.protocol.carlife

import com.geekplay.maintenance.ProjectionControllerChannels
import com.geekplay.maintenance.ProjectionControllerProtocolSupport
import com.geekplay.maintenance.ProjectionControllerValidationFailure
import com.geekplay.transport.BlockingDuplexByteStream

object CarLifeControllerMaintenanceSupport : ProjectionControllerProtocolSupport {
    override val protocolId = CARLIFE_PROTOCOL_ID
    override val channel = ProjectionControllerChannels.SERIAL_PORT

    override fun validateCandidateLink(
        stream: BlockingDuplexByteStream,
    ): ProjectionControllerValidationFailure? =
        try {
            stream.recv(maxBytes = 1, timeoutMillis = 0)
            null
        } catch (error: Throwable) {
            if (error is Error) throw error
            ProjectionControllerValidationFailure(
                code = "carlife-spp-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        }
}
