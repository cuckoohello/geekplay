package com.geekplay

import com.geekplay.ui.host.HostSafeAreaEditorPolicy
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Test

class SafeAreaEditorPolicyTest {
    @Test
    fun defaultAreaUsesQuarterInsetsFromEveryEdge() {
        assertEquals(
            DisplayArea(480, 270, 1_440, 810),
            HostSafeAreaEditorPolicy.defaultArea(DisplaySize(1_920, 1_080)),
        )
    }

    @Test
    fun defaultAreaPreservesExistingRoundHalfUpPolicy() {
        assertEquals(
            DisplayArea(1, 1, 2, 2),
            HostSafeAreaEditorPolicy.defaultArea(DisplaySize(3, 3)),
        )
    }
}
