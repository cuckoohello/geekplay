package com.geekplay

import com.geekplay.projection.ConnectionMethodKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessOnboardingPolicyTest {
    @Test
    fun firstWirelessLaunchWaitsForExplicitUserAction() {
        assertTrue(
            waitsForExplicitUserStart(
                kind = ConnectionMethodKind.WIRELESS,
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            ),
        )
    }

    @Test
    fun explicitLaunchesAndWiredSelectionNeverWaitForWirelessOnboarding() {
        listOf(
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.RECOVERY_RESUME,
            ProjectionLaunchTrigger.USER_RETURN,
        ).forEach { trigger ->
            assertFalse(
                waitsForExplicitUserStart(
                    kind = ConnectionMethodKind.WIRELESS,
                    trigger = trigger,
                ),
            )
        }
        assertFalse(
            waitsForExplicitUserStart(
                kind = ConnectionMethodKind.USB,
                trigger = ProjectionLaunchTrigger.USER_OPEN,
            ),
        )
    }

    @Test
    fun onlyExplicitWirelessLaunchesRequestImmediateProtocolStart() {
        listOf(
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
        ).forEach { trigger ->
            assertTrue(
                requestsImmediateWirelessStart(
                    kind = ConnectionMethodKind.WIRELESS,
                    trigger = trigger,
                ),
            )
        }
        listOf(
            null,
            ProjectionLaunchTrigger.USER_OPEN,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.RECOVERY_RESUME,
            ProjectionLaunchTrigger.USER_RETURN,
        ).forEach { trigger ->
            assertFalse(
                requestsImmediateWirelessStart(
                    kind = ConnectionMethodKind.WIRELESS,
                    trigger = trigger,
                ),
            )
        }
        assertFalse(
            requestsImmediateWirelessStart(
                kind = ConnectionMethodKind.USB,
                trigger = ProjectionLaunchTrigger.USER_START,
            ),
        )
    }
}
