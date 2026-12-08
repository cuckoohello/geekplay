package com.geekplay

import org.junit.Assert.assertEquals
import org.junit.Test

class BootLaunchPolicyTest {
    @Test
    fun ordinaryBootBehaviorRemainsOptIn() {
        assertEquals(
            BootLaunchTarget.ProjectionLauncher,
            bootLaunchTarget(autoStartEnabled = true),
        )
        assertEquals(
            BootLaunchTarget.None,
            bootLaunchTarget(autoStartEnabled = false),
        )
    }
}
