package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoOutputPacerTest {
    private val releases = mutableListOf<Triple<String, Int, Boolean>>()
    private var now = 0L
    private val pacer = VideoOutputPacer<String>(
        refreshPeriodNs = 16_000_000L,
        release = { token, index, render -> releases += Triple(token, index, render) },
        clock = { now },
    )

    @Test
    fun firstFrameIsReleasedImmediately() {
        pacer.onOutput("codec", 1, true)

        assertEquals(listOf(Triple("codec", 1, true)), releases)
    }

    @Test
    fun secondFrameInsideTheRefreshWindowIsHeldUntilItsDeadline() {
        pacer.onOutput("codec", 1, true)
        now = 5_000_000L
        pacer.onOutput("codec", 2, true)

        assertEquals(listOf(Triple("codec", 1, true)), releases)
        assertEquals(16_000_000L, pacer.nextDeadlineNs())

        now = 16_000_000L
        pacer.releaseDue()

        assertEquals(listOf(Triple("codec", 1, true), Triple("codec", 2, true)), releases)
        assertNull(pacer.nextDeadlineNs())
    }

    @Test
    fun newerFrameShowsTheHeldFrameAndKeepsOnlyTheNewest() {
        pacer.onOutput("codec", 1, true)
        now = 5_000_000L
        pacer.onOutput("codec", 2, true)
        now = 10_000_000L
        pacer.onOutput("codec", 3, true)

        assertEquals(
            listOf(Triple("codec", 1, true), Triple("codec", 2, true)),
            releases,
        )
        assertEquals(26_000_000L, pacer.nextDeadlineNs())
    }

    @Test
    fun closingReleasesTheHeldFrameWithoutRendering() {
        pacer.onOutput("codec", 1, true)
        now = 5_000_000L
        pacer.onOutput("codec", 2, true)

        pacer.releaseHeld(render = false)

        assertEquals(
            listOf(Triple("codec", 1, true), Triple("codec", 2, false)),
            releases,
        )
        assertNull(pacer.nextDeadlineNs())
    }
}
