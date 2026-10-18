package com.geekplay

import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import org.junit.Assert.assertEquals
import org.junit.Test

class BootLaunchPolicyTest {
    @Test
    fun pendingRecoveryTakesPriorityOverOrdinaryAutoStart() {
        assertEquals(
            BootLaunchTarget.Recovery(method("carplay", "wireless")),
            bootLaunchTarget(
                recoveryMethod = method("carplay", "wireless"),
                autoStartEnabled = true,
            ),
        )
        assertEquals(
            BootLaunchTarget.Recovery(method("carlife", "hotspot")),
            bootLaunchTarget(
                recoveryMethod = method("carlife", "hotspot"),
                autoStartEnabled = false,
            ),
        )
        assertEquals(
            BootLaunchTarget.Recovery(method("hicar", "usb")),
            bootLaunchTarget(
                recoveryMethod = method("hicar", "usb"),
                autoStartEnabled = true,
            ),
        )
    }

    @Test
    fun ordinaryBootBehaviorRemainsOptIn() {
        assertEquals(
            BootLaunchTarget.ProjectionLauncher,
            bootLaunchTarget(recoveryMethod = null, autoStartEnabled = true),
        )
        assertEquals(
            BootLaunchTarget.None,
            bootLaunchTarget(recoveryMethod = null, autoStartEnabled = false),
        )
    }

    private fun method(protocol: String, method: String) =
        ConnectionMethodKey(ProtocolId(protocol), ConnectionMethodId(method))
}
