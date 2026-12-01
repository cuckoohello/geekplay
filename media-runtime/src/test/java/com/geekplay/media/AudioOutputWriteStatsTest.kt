package com.geekplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioOutputWriteStatsTest {
    @Test
    fun emitsBoundedIntervalAggregateAndResetsCounters() {
        val stats = AudioOutputWriteStats(startNs = 1_000L, intervalNs = 1_000L)

        assertNull(
            stats.record(
                nowNs = 1_500L,
                requestedBytes = 4_096,
                resultBytes = 4_096,
                elapsedNs = 100_000L,
                queuedBytes = 12_288L,
            ),
        )
        val first = requireNotNull(
            stats.record(
                nowNs = 2_000L,
                requestedBytes = 4_096,
                resultBytes = 2_048,
                elapsedNs = 300_000L,
                queuedBytes = 6_144L,
            ),
        )

        assertEquals(1_000L, first.elapsedNs)
        assertEquals(2, first.calls)
        assertEquals(8_192L, first.requestedBytes)
        assertEquals(6_144L, first.writtenBytes)
        assertEquals(1, first.shortWrites)
        assertEquals(0, first.zeroWrites)
        assertEquals(0, first.errorWrites)
        assertEquals(200L, first.averageWriteUs)
        assertEquals(300L, first.maximumWriteUs)
        assertEquals(6_144L, first.latestQueuedBytes)
        assertEquals(12_288L, first.maximumQueuedBytes)

        val second = requireNotNull(
            stats.record(
                nowNs = 3_000L,
                requestedBytes = 2_048,
                resultBytes = 0,
                elapsedNs = 50_000L,
                queuedBytes = 0L,
            ),
        )
        assertEquals(1, second.calls)
        assertEquals(0L, second.writtenBytes)
        assertEquals(0, second.shortWrites)
        assertEquals(1, second.zeroWrites)
        assertEquals(0, second.errorWrites)
        assertEquals(0L, second.maximumQueuedBytes)
    }

    @Test
    fun accountsForErrorsWithoutTreatingThemAsShortWrites() {
        val stats = AudioOutputWriteStats(startNs = 0L, intervalNs = 10L)

        val snapshot = requireNotNull(
            stats.record(
                nowNs = 10L,
                requestedBytes = 4_096,
                resultBytes = -3,
                elapsedNs = 10_000L,
                queuedBytes = 8_192L,
            ),
        )

        assertEquals(0L, snapshot.writtenBytes)
        assertEquals(0, snapshot.shortWrites)
        assertEquals(0, snapshot.zeroWrites)
        assertEquals(1, snapshot.errorWrites)
        assertEquals(10L, snapshot.averageWriteUs)
        assertEquals(10L, snapshot.maximumWriteUs)
    }
}
