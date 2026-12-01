package com.geekplay.protocol.carplay

import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryOutcome
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.network.WirelessBluetoothReadiness
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayConnectionDiscoveryReadinessTest {
    @Test
    fun disabledAndUnavailableBluetoothAreTypedDiscoveryFailures() {
        assertEquals(
            ConnectionDiscoveryFailureKind.SETUP_REQUIRED,
            wirelessBluetoothDiscoveryOutcome(
                WirelessBluetoothReadiness.DISABLED,
                emptyList(),
            ).failureKind(),
        )
        assertEquals(
            ConnectionDiscoveryFailureKind.UNAVAILABLE,
            wirelessBluetoothDiscoveryOutcome(
                WirelessBluetoothReadiness.UNAVAILABLE,
                emptyList(),
            ).failureKind(),
        )
    }

    @Test
    fun readyBluetoothAllowsDiscovery() {
        assertEquals(
            emptyList<ConnectionDiscoveryTarget>(),
            (
                wirelessBluetoothDiscoveryOutcome(
                    WirelessBluetoothReadiness.READY,
                    emptyList(),
                ) as ConnectionDiscoveryOutcome.Completed
            ).targets,
        )
    }

    private fun ConnectionDiscoveryOutcome.failureKind(): ConnectionDiscoveryFailureKind =
        (this as ConnectionDiscoveryOutcome.Failed).failure.kind
}
