package com.shilapi.xcertplay.mfi

const val DEFAULT_MAXIMUM_CERTIFICATE_OUTPUT_LENGTH = 65_525

/** Certificate and signing contract implemented by the bundled local software identity. */
interface MfiAuthenticator {
    fun protocolMajor(): Int

    fun readCertificate(
        maximumOutputLength: Int = DEFAULT_MAXIMUM_CERTIFICATE_OUTPUT_LENGTH,
    ): ByteArray

    fun signChallenge(challenge: ByteArray): ByteArray
}

sealed class MfiException(message: String, cause: Throwable? = null) : Exception(message, cause)

class MfiInvalidDataException(message: String, cause: Throwable? = null) : MfiException(message, cause)
