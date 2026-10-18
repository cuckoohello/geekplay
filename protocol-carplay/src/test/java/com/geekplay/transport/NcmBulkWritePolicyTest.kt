package com.geekplay.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NcmBulkWritePolicyTest {
    @Test
    fun writeAttemptsUseShortSlicesWithoutExceedingTheRemainingDeadline() {
        assertEquals(20, ncmBulkWriteAttemptMillis(2_000))
        assertEquals(20, ncmBulkWriteAttemptMillis(20))
        assertEquals(7, ncmBulkWriteAttemptMillis(7))
        assertThrows(IllegalArgumentException::class.java) {
            ncmBulkWriteAttemptMillis(0)
        }
    }
}
