package com.shilapi.xcertplay.media

internal data class VideoDecoderAttempt(val codecName: String?, val tuned: Boolean)

internal fun videoDecoderAttempts(softwareNames: List<String>): List<VideoDecoderAttempt> =
    listOf(VideoDecoderAttempt(null, true), VideoDecoderAttempt(null, false)) +
        softwareNames.distinct().map { VideoDecoderAttempt(it, false) }

/** API 21–28 has no MediaCodecInfo.isSoftwareOnly; only recognize known platform software names. */
internal fun isLegacySoftwareVideoDecoder(name: String): Boolean =
    name.startsWith("OMX.google.", ignoreCase = true) ||
        name.startsWith("c2.android.", ignoreCase = true)

/** A failed configure/start owns a resource too. Release it before trying another decoder. */
internal fun <T : Any> configureVideoDecoderWithFallback(
    attempts: List<VideoDecoderAttempt>,
    create: (VideoDecoderAttempt) -> T,
    configureAndStart: (T, VideoDecoderAttempt) -> Unit,
    release: (T) -> Unit,
    onFailure: (VideoDecoderAttempt, Throwable) -> Unit,
): T? {
    for (attempt in attempts) {
        var candidate: T? = null
        try {
            candidate = create(attempt)
            configureAndStart(candidate, attempt)
            return candidate
        } catch (error: Throwable) {
            candidate?.let {
                try {
                    release(it)
                } catch (releaseError: Throwable) {
                    if (releaseError is Error) {
                        if (releaseError !== error) releaseError.addSuppressed(error)
                        throw releaseError
                    }
                    if (releaseError !== error) error.addSuppressed(releaseError)
                }
            }
            if (error is Error) throw error
            onFailure(attempt, error)
        }
    }
    return null
}
