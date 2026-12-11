package com.geekplay.usage

import com.geekplay.projection.ConnectionMethodKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageAttemptTrackerTest {
    @Test
    fun newAttemptSupersedesTheSameProtocolAndMethodOnly() {
        val tracker = UsageAttemptTracker()
        val first = attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.USER)
        val other = attempt("carplay", ConnectionMethodKind.WIRELESS, UsageTrigger.AUTO_START)

        assertEquals(emptyList<PendingUsageAttempt>(), tracker.begin(first))
        assertEquals(emptyList<PendingUsageAttempt>(), tracker.begin(other))

        val replacement = attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.RETRY)
        assertEquals(listOf(first), tracker.begin(replacement))
        assertEquals(2, tracker.size)
    }

    @Test
    fun terminalStateConsumesTheNewestMatchingAttempt() {
        val tracker = UsageAttemptTracker()
        tracker.begin(attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.USER))
        val latest = attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.RETRY)
        tracker.begin(latest)

        assertEquals(
            latest,
            tracker.complete("carlife", ConnectionMethodKind.WIRELESS),
        )
        assertNull(tracker.complete("carlife", ConnectionMethodKind.WIRELESS))
    }

    @Test
    fun missingCapabilityFallsBackToProtocolMatching() {
        val tracker = UsageAttemptTracker()
        val attempt = attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.USER)
        tracker.begin(attempt)

        assertEquals(attempt, tracker.complete("carlife", null))
    }

    @Test
    fun cancelMatchesOnlyTheStoppingProtocolWhenKnown() {
        val tracker = UsageAttemptTracker()
        val carlife = attempt("carlife", ConnectionMethodKind.WIRELESS, UsageTrigger.USER)
        val carplay = attempt("carplay", ConnectionMethodKind.WIRELESS, UsageTrigger.AUTO_START)
        tracker.begin(carlife)
        tracker.begin(carplay)

        assertEquals(
            listOf(carlife),
            tracker.cancel("carlife", ConnectionMethodKind.WIRELESS),
        )
        assertEquals(1, tracker.size)
        assertEquals(listOf(carplay), tracker.cancelAll())
        assertEquals(0, tracker.size)
    }

    private fun attempt(
        protocol: String,
        method: ConnectionMethodKind,
        trigger: UsageTrigger,
    ) = PendingUsageAttempt(
        protocol = protocol,
        method = method,
        trigger = trigger,
        networkMode = UsageNetworkMode.LOCAL_ONLY_HOTSPOT,
    )
}
