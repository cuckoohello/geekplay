package com.geekplay

import com.geekplay.ui.host.HostSafeAreaEditorPolicy
import com.geekplay.vehicle.DisplayArea
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Test

class SafeAreaEditorPolicyTest {
    @Test
    fun defaultAreaUsesTheFullRealCanvas() {
        assertEquals(
            DisplayArea(0, 0, 1_920, 1_080),
            HostSafeAreaEditorPolicy.defaultArea(DisplaySize(1_920, 1_080)),
        )
    }

    @Test
    fun defaultAreaDoesNotCropSmallOrOddSizedCanvases() {
        assertEquals(
            DisplayArea(0, 0, 3, 3),
            HostSafeAreaEditorPolicy.defaultArea(DisplaySize(3, 3)),
        )
    }
}
