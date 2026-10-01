package com.shilapi.xcertplay.media

import org.junit.Assert.*
import org.junit.Test

class VideoDecoderFallbackTest {
    private class Decoder(val attempt: VideoDecoderAttempt) {
        var released = false
    }

    @Test fun triesTunedThenMinimalThenEveryAvailableSoftwareDecoder() {
        val attempts = videoDecoderAttempts(listOf("OMX.google.h264.decoder", "c2.android.avc.decoder"))
        // Each possible winning decoder must preserve ownership while releasing earlier failures.
        for (winner in attempts.indices) {
            val created = mutableListOf<Decoder>()
            val failed = mutableListOf<VideoDecoderAttempt>()
            val selected = configureVideoDecoderWithFallback(
                attempts,
                create = { Decoder(it).also(created::add) },
                configureAndStart = { _, attempt ->
                    if (attempt != attempts[winner]) throw IllegalStateException("Vendor rejected format")
                },
                release = { it.released = true },
                onFailure = { attempt, _ -> failed += attempt },
            )
            assertEquals(attempts[winner], selected?.attempt)
            assertEquals(winner + 1, created.size)
            assertTrue(created.dropLast(1).all { it.released })
            assertFalse(created.last().released)
            assertEquals(attempts.take(winner), failed)
        }
    }

    @Test fun totalFailureReportsEveryAttemptAndReleasesEveryAllocatedCodec() {
        val created = mutableListOf<Decoder>()
        val errors = mutableListOf<Throwable>()
        val result = configureVideoDecoderWithFallback(
            videoDecoderAttempts(listOf("OMX.google.h264.decoder")),
            create = {
                if (it.codecName != null) throw IllegalArgumentException("Unavailable codec")
                Decoder(it).also(created::add)
            },
            configureAndStart = { _, _ -> throw IllegalStateException("Start failed") },
            release = { it.released = true },
            onFailure = { _, error -> errors += error },
        )
        assertNull(result)
        assertEquals(3, errors.size)
        assertEquals(2, created.size)
        assertTrue(created.all { it.released })
    }

    @Test fun fatalFailureReleasesCandidateWithoutTryingAnotherDecoder() {
        var released = 0
        var created = 0
        assertThrows(AssertionError::class.java) {
            configureVideoDecoderWithFallback(
                videoDecoderAttempts(emptyList()),
                create = { created++; Decoder(it) },
                configureAndStart = { _, _ -> throw AssertionError("Fatal codec failure") },
                release = { released++ },
                onFailure = { _, _ -> fail("Fatal errors must propagate") },
            )
        }
        assertEquals(1, created)
        assertEquals(1, released)
    }

    @Test fun releaseFailurePreservesConfigureEvidenceAndFatalReleaseDoesNotRetry() {
        for (fatal in listOf(false, true)) {
            val releaseError: Throwable = if (fatal) AssertionError("Release failed")
                else IllegalStateException("Release failed")
            val reports = mutableListOf<Throwable>()
            var creates = 0
            val configureError = IllegalStateException("Configure failed")
            val configure = {
                configureVideoDecoderWithFallback(
                    videoDecoderAttempts(emptyList()),
                    create = { creates++; Decoder(it) },
                    configureAndStart = { _, _ -> throw configureError },
                    release = { throw releaseError },
                    onFailure = { _, error -> reports += error },
                )
            }
            if (fatal) {
                assertSame(releaseError, assertThrows(AssertionError::class.java) { configure() })
                assertEquals(1, creates)
                assertTrue(releaseError.suppressed.contains(configureError))
                assertTrue(reports.isEmpty())
            } else {
                assertNull(configure())
                assertEquals(2, creates)
                assertEquals(2, reports.size)
                assertTrue(reports.all { it.suppressed.contains(releaseError) })
            }
        }
    }

    @Test fun legacyDiscoveryOnlyRecognizesKnownSoftwareNamesAndDeduplicates() {
        for (name in listOf("OMX.google.h264.decoder", "c2.android.avc.decoder")) {
            assertTrue(isLegacySoftwareVideoDecoder(name))
        }
        for (name in listOf("OMX.MTK.VIDEO.DECODER.AVC", "OMX.qcom.video.decoder.avc", "vendor.google.avc")) {
            assertFalse(isLegacySoftwareVideoDecoder(name))
        }
        assertEquals(
            listOf(
                VideoDecoderAttempt(null, true), VideoDecoderAttempt(null, false),
                VideoDecoderAttempt("OMX.google.h264.decoder", false),
            ),
            videoDecoderAttempts(listOf("OMX.google.h264.decoder", "OMX.google.h264.decoder")),
        )
    }
}
