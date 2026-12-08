package com.geekplay.protocol.carplay

import android.content.Context
import com.geekplay.iap2.session.Iap2Session
import com.geekplay.mfi.LocalMfiAuthenticationClient
import com.geekplay.maintenance.ProjectionControllerChannels
import com.geekplay.maintenance.ProjectionControllerProtocolSupport
import com.geekplay.maintenance.ProjectionControllerValidationFailure
import com.geekplay.transport.BlockingDuplexByteStream

data class CarPlayLinkValidationFailure(
    val code: String,
    val detail: String,
)

/**
 * Narrow CarPlay API for an OEM platform's recovery workflow.
 *
 * Platform modules can validate a replacement controller without importing iAP2 or MFi
 * implementations. The platform still owns firmware, root and transport operations; the CarPlay
 * vertical owns all Apple protocol interpretation.
 */
object CarPlayPlatformMaintenanceSupport {
    fun verifyBundledMfiCredentials(
        context: Context,
        certificateAssetPath: String,
        privateKeyAssetPath: String,
    ) {
        context.applicationContext.assets.open(certificateAssetPath).use { certificate ->
            context.applicationContext.assets.open(privateKeyAssetPath).use { privateKey ->
                LocalMfiAuthenticationClient.load(certificate, privateKey).protocolMajor()
            }
        }
    }

    fun validateIap2Link(
        stream: BlockingDuplexByteStream,
        readyTimeoutMillis: Long,
        traceContext: String,
    ): CarPlayLinkValidationFailure? {
        require(readyTimeoutMillis >= 0)
        var session: Iap2Session? = null
        return try {
            session = Iap2Session.openWireless(stream, traceContext = traceContext)
            if (session.awaitReady(readyTimeoutMillis)) {
                null
            } else {
                CarPlayLinkValidationFailure(
                    code = "iap2-ready-timeout",
                    detail = "Candidate controller did not reach iAP2 ready",
                )
            }
        } catch (error: Throwable) {
            if (error is Error) throw error
            CarPlayLinkValidationFailure(
                code = "iap2-validation-failed",
                detail = error.message ?: error.javaClass.simpleName,
            )
        } finally {
            runCatching { session?.close() }
            if (session == null) runCatching { stream.close() }
        }
    }
}

class CarPlayControllerMaintenanceSupport(
    private val context: Context,
) : ProjectionControllerProtocolSupport {
    override val protocolId = CARPLAY_PROTOCOL_ID
    override val channel = ProjectionControllerChannels.ACCESSORY_CONTROL

    override fun preflight(): ProjectionControllerValidationFailure? =
        runCatching {
            CarPlayPlatformMaintenanceSupport.verifyBundledMfiCredentials(
                context = context,
                certificateAssetPath = MFI_CERTIFICATE_ASSET,
                privateKeyAssetPath = MFI_PRIVATE_KEY_ASSET,
            )
        }.fold(
            onSuccess = { null },
            onFailure = { error ->
                if (error is Error) throw error
                ProjectionControllerValidationFailure(
                    code = "mfi-preflight-failed",
                    detail = error.message ?: error.javaClass.simpleName,
                )
            },
        )

    override fun validateCandidateLink(
        stream: BlockingDuplexByteStream,
    ): ProjectionControllerValidationFailure? =
        CarPlayPlatformMaintenanceSupport.validateIap2Link(
            stream = stream,
            readyTimeoutMillis = IAP2_READY_TIMEOUT_MILLIS,
            traceContext = "projection-controller-recovery-validation",
        )?.let { failure ->
            ProjectionControllerValidationFailure(
                code = failure.code,
                detail = failure.detail,
            )
        }

    private companion object {
        const val MFI_CERTIFICATE_ASSET = "offline-mfi/certificate.p7b"
        const val MFI_PRIVATE_KEY_ASSET = "offline-mfi/identity.pk8"
        const val IAP2_READY_TIMEOUT_MILLIS = 15_000L
    }
}
