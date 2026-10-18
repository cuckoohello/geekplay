package com.geekplay.protocol.carlife

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeStartupPrerequisiteStateTest {
    @Test
    fun unresolvedMicrophonePermissionBlocksStartup() {
        assertFalse(
            CarLifeStartupPrerequisiteState(
                microphoneAvailable = false,
                microphonePermissionResolved = false,
            ).readyToStart,
        )
    }

    @Test
    fun deniedMicrophonePermissionIsAResolvedOptionalCapability() {
        assertTrue(
            CarLifeStartupPrerequisiteState(
                microphoneAvailable = false,
                microphonePermissionResolved = true,
            ).readyToStart,
        )
    }

    @Test
    fun grantedMicrophonePermissionEnablesStartupAndUplink() {
        val state = CarLifeStartupPrerequisiteState(
            microphoneAvailable = true,
            microphonePermissionResolved = true,
        )

        assertTrue(state.readyToStart)
        assertTrue(state.microphoneAvailable)
    }
}
