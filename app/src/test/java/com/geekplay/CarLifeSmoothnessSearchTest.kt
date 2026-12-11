package com.geekplay

import com.geekplay.media.VideoSmoothnessSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarLifeSmoothnessSearchTest {
    @Test
    fun startsAtTheUserSelectedResolutionTier() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 6)

        assertEquals(CarLifeSmoothnessMode(30, 7), search.candidate)
    }

    @Test
    fun lowersResolutionBeforeLoweringTheThirtyFpsBaseline() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 10)

        search.verify(30, 10, SmoothnessOutcome.OVERLOADED)
        search.verify(30, 8, SmoothnessOutcome.OVERLOADED)
        search.verify(30, 7, SmoothnessOutcome.STABLE)

        assertEquals(CarLifeSmoothnessMode(30, 7), search.best)
        assertEquals(CarLifeSmoothnessMode(45, 7), search.candidate)
    }

    @Test
    fun lowersFrameRateOnlyAfterTheLowestResolutionIsOverloaded() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 3)

        search.verify(30, 3, SmoothnessOutcome.OVERLOADED)
        search.verify(20, 3, SmoothnessOutcome.STABLE)

        assertEquals(CarLifeSmoothnessMode(20, 3), search.best)
        assertEquals(CarLifeSmoothnessMode(25, 3), search.candidate)
    }

    @Test
    fun floorBisectionContinuesBelowTwenty() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 3)

        search.verify(30, 3, SmoothnessOutcome.OVERLOADED)
        search.verify(20, 3, SmoothnessOutcome.OVERLOADED)
        search.verify(15, 3, SmoothnessOutcome.STABLE)

        assertEquals(CarLifeSmoothnessMode(15, 3), search.best)
        assertNull(search.candidate)
    }

    @Test
    fun overloadAtAHigherRateSettlesBackToThirty() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 10)

        search.verify(30, 10, SmoothnessOutcome.STABLE)
        search.verify(45, 10, SmoothnessOutcome.OVERLOADED)
        search.verify(35, 10, SmoothnessOutcome.OVERLOADED)

        assertEquals(CarLifeSmoothnessMode(30, 10), search.best)
        assertNull(search.candidate)
    }

    @Test
    fun contentLimitedSourceKeepsTheCurrentTierWithoutProbingHigherRates() {
        val mode = CarLifeSmoothnessMode(30, 6)
        val sample = VideoSmoothnessSample(10_000_000_000L, 300, 298, 34_000_000L, 0)

        assertEquals(SmoothnessOutcome.STABLE, classifyCarLifeSmoothness(mode, sample))
        assertEquals(
            SmoothnessOutcome.OVERLOADED,
            classifyCarLifeSmoothness(mode, sample.copy(outputStalls = 3)),
        )
        assertEquals(
            SmoothnessOutcome.STABLE_SOURCE_LIMITED,
            classifyCarLifeSmoothness(mode, sample.copy(inputFrames = 200, outputFrames = 200)),
        )
        assertEquals(
            SmoothnessOutcome.STABLE_SOURCE_LIMITED,
            classifyCarLifeSmoothness(
                mode,
                sample.copy(
                    inputFrames = 200,
                    outputFrames = 200,
                    longestInputGapNs = 500_000_000L,
                ),
            ),
        )
        assertEquals(
            SmoothnessOutcome.UNVERIFIED,
            classifyCarLifeSmoothness(mode, sample.copy(inputFrames = 20, outputFrames = 20)),
        )
    }

    @Test
    fun sourceLimitedTrialStopsAtTheCurrentTier() {
        val search = CarLifeSmoothnessSearch(60, startScaleStep = 8)

        search.verify(30, 8, SmoothnessOutcome.STABLE_SOURCE_LIMITED)

        assertEquals(CarLifeSmoothnessMode(30, 8), search.best)
        assertNull(search.candidate)
    }

    private fun CarLifeSmoothnessSearch.verify(
        fps: Int,
        scaleStep: Int,
        outcome: SmoothnessOutcome,
    ) {
        assertEquals(CarLifeSmoothnessMode(fps, scaleStep), candidate)
        report(outcome)
    }
}
