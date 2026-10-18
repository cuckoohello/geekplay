package com.geekplay.orchestration

import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothFailureKind
import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessHandoffTest {
    @Test
    fun activeTunnelKeepsHandoffAliveAfterBluetoothBootstrapCloses() {
        assertTrue(
            isWirelessHandoffInProgress(
                handoffRequested = false,
                tunnelActive = true,
                sessionActive = true,
            ),
        )
    }

    @Test
    fun ordinaryBootstrapLossStillFailsWithoutHandoffState() {
        assertFalse(
            isWirelessHandoffInProgress(
                handoffRequested = false,
                tunnelActive = false,
                sessionActive = false,
            ),
        )
    }

    @Test
    fun adapterControlsWhetherAnotherPhoneMayBeTried() {
        assertTrue(mayTryNextWirelessBluetoothDevice(IOException("standard failure")))
        assertTrue(
            mayTryNextWirelessBluetoothDevice(
                WirelessBluetoothConnectException(
                    backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
                    kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                    mayTryNextDevice = true,
                    message = "candidate-specific failure",
                ),
            ),
        )
        assertFalse(
            mayTryNextWirelessBluetoothDevice(
                WirelessBluetoothConnectException(
                    backend = WirelessBluetoothBackendType.PLATFORM_SPP,
                    kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                    mayTryNextDevice = false,
                    message = "daemon request may already be active",
                ),
            ),
        )
    }
}
