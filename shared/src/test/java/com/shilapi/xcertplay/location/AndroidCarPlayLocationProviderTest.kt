package com.shilapi.xcertplay.location

import com.shilapi.xcertplay.transport.CarPlayLocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidCarPlayLocationProviderTest {
    @Test
    fun selectsNewestFreshFixAfterDiscardingFixesWithoutTimestamps() {
        val selected = newestFreshCarPlayLocationFix(
            fixes = sequenceOf(
                fix(latitude = 30.0, timestampMillis = null),
                fix(latitude = 31.0, timestampMillis = 70_000L),
                fix(latitude = 32.0, timestampMillis = 90_000L),
                fix(latitude = 33.0, timestampMillis = 20_000L),
            ),
            nowMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNotNull(selected)
        assertEquals(32.0, selected!!.latitudeDegrees, 0.0)
    }

    @Test
    fun returnsNoFixWhenEveryTimestampIsMissingOrExpired() {
        val selected = newestFreshCarPlayLocationFix(
            fixes = sequenceOf(
                fix(latitude = 30.0, timestampMillis = null),
                fix(latitude = 31.0, timestampMillis = 10_000L),
            ),
            nowMillis = 100_000L,
            maximumAgeMillis = 30_000L,
        )

        assertNull(selected)
    }

    private fun fix(latitude: Double, timestampMillis: Long?) = CarPlayLocationFix(
        latitudeDegrees = latitude,
        longitudeDegrees = 120.0,
        timestampMillis = timestampMillis,
    )
}
