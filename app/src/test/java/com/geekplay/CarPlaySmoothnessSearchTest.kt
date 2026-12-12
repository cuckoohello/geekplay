package com.geekplay

import com.geekplay.media.VideoCodec.H264
import com.geekplay.media.VideoCodec.H265
import com.geekplay.media.VideoSmoothnessSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarPlaySmoothnessSearchTest {
    @Test
    fun startsAtTheUserSelectedResolutionTier() {
        val search = CarPlaySmoothnessSearch(60, startScaleStep = 6)

        assertEquals(SmoothnessMode(H265, 30, 7), search.candidate)
    }

    @Test
    fun searchesFromHevc30AndOnlyTestsAvcThatCanBeatIt() {
        val search = CarPlaySmoothnessSearch(60)
        search.verify(H265, 30, SmoothnessOutcome.STABLE)
        search.verify(H265, 45, SmoothnessOutcome.STABLE)
        search.verify(H265, 55, SmoothnessOutcome.OVERLOADED)
        search.verify(H265, 50, SmoothnessOutcome.STABLE)
        search.verify(H264, 55, SmoothnessOutcome.STABLE)
        search.verify(H264, 60, SmoothnessOutcome.OVERLOADED)
        assertEquals(SmoothnessMode(H264, 55), search.best)
        assertNull(search.candidate)
    }

    @Test
    fun dropsResolutionBeforeLoweringTheThirtyFpsBaseline() {
        val search = CarPlaySmoothnessSearch(60)
        search.verify(H265, 30, SmoothnessOutcome.OVERLOADED)
        search.verify(H264, 30, SmoothnessOutcome.OVERLOADED)
        search.verify(H265, 30, SmoothnessOutcome.STABLE, scaleStep = 8)
        assertEquals(SmoothnessMode(H265, 30, 8), search.best)
        assertEquals(SmoothnessMode(H265, 45, 8), search.candidate)
    }

    @Test
    fun reducesFrameRateOnlyAfterTheLowestResolutionIsOverloaded() {
        val search = CarPlaySmoothnessSearch(60, startScaleStep = 3)
        search.verify(H265, 30, SmoothnessOutcome.OVERLOADED, scaleStep = 3)
        search.verify(H264, 30, SmoothnessOutcome.OVERLOADED, scaleStep = 3)
        search.verify(H264, 20, SmoothnessOutcome.STABLE, scaleStep = 3)
        assertEquals(SmoothnessMode(H264, 20, 3), search.best)
        assertEquals(SmoothnessMode(H264, 25, 3), search.candidate)
    }

    @Test
    fun confirmedDecoderFailureStartsAvcAtThirty() {
        val search = CarPlaySmoothnessSearch(60)
        search.verify(H265, 30, SmoothnessOutcome.DECODER_FAILED)
        assertEquals(SmoothnessMode(H264, 30), search.candidate)
        assertNull(search.best)
    }

    @Test
    fun keepsAvcAfterHevcDecoderFailureWhenResolutionDrops() {
        val search = CarPlaySmoothnessSearch(60)
        search.verify(H265, 30, SmoothnessOutcome.DECODER_FAILED)
        search.verify(H264, 30, SmoothnessOutcome.OVERLOADED)
        assertEquals(SmoothnessMode(H264, 30, 8), search.candidate)
    }

    @Test
    fun unverifiedHigherRateKeepsTheMeasuredBaselineWithoutInventingABound() {
        val search = CarPlaySmoothnessSearch(60)
        search.verify(H265, 30, SmoothnessOutcome.STABLE)
        search.verify(H265, 45, SmoothnessOutcome.UNVERIFIED)
        assertEquals(SmoothnessMode(H265, 30), search.best)
        assertNull(search.candidate)
    }

    @Test
    fun sourceCadenceAndCodecMustMatchBeforeJudgingTheOutput() {
        val candidate = SmoothnessMode(H265, 45)
        val sample = VideoSmoothnessSample(10_000_000_000L, 450, 448, 34_000_000L, 0)
        assertEquals(SmoothnessOutcome.STABLE, classifySmoothness(candidate, H265, sample))
        assertEquals(SmoothnessOutcome.OVERLOADED, classifySmoothness(candidate, H265, sample.copy(outputStalls = 3)))
        assertEquals(SmoothnessOutcome.OVERLOADED, classifySmoothness(candidate, H265, sample.copy(outputFrames = 398)))
        assertEquals(SmoothnessOutcome.UNVERIFIED, classifySmoothness(candidate, H264, sample))
        assertEquals(
            SmoothnessOutcome.STABLE_SOURCE_LIMITED,
            classifySmoothness(candidate, H265, sample.copy(inputFrames = 300, outputFrames = 300)),
        )
        assertEquals(SmoothnessOutcome.UNVERIFIED, classifySmoothness(candidate, H265, sample.copy(longestInputGapNs = 400_000_000L)))
    }

    @Test
    fun sourceLimitedTrialStopsAtTheCurrentMode() {
        val search = CarPlaySmoothnessSearch(60)

        search.verify(H265, 30, SmoothnessOutcome.STABLE_SOURCE_LIMITED)

        assertEquals(SmoothnessMode(H265, 30, 10), search.best)
        assertNull(search.candidate)
    }

    private fun CarPlaySmoothnessSearch.verify(
        codec: com.geekplay.media.VideoCodec,
        fps: Int,
        outcome: SmoothnessOutcome,
        scaleStep: Int = 10,
    ) {
        assertEquals(SmoothnessMode(codec, fps, scaleStep), candidate)
        report(outcome)
    }
}
