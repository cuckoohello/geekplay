package com.geekplay.orchestration

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayPermissionPollingTest {
    @Test
    fun permissionPollingIsFrontLoadedThenBacksOff() {
        assertEquals(50L, permissionPollDelayMillis(0))
        assertEquals(100L, permissionPollDelayMillis(1))
        assertEquals(200L, permissionPollDelayMillis(2))
        assertEquals(500L, permissionPollDelayMillis(3))
        assertEquals(500L, permissionPollDelayMillis(100))
    }
}
