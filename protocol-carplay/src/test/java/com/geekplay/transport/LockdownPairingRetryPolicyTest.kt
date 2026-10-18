package com.geekplay.transport

import org.junit.Assert.assertEquals
import org.junit.Test

class LockdownPairingRetryPolicyTest {
    @Test
    fun trustPollingIsFrontLoadedThenBacksOff() {
        assertEquals(100L, lockdownPairingRetryDelayMillis(0))
        assertEquals(200L, lockdownPairingRetryDelayMillis(1))
        assertEquals(500L, lockdownPairingRetryDelayMillis(2))
        assertEquals(1_000L, lockdownPairingRetryDelayMillis(3))
        assertEquals(1_000L, lockdownPairingRetryDelayMillis(100))
    }
}
