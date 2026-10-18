package com.geekplay.protocol.carlife

import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothFailureKind
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidCarLifeWirelessEndpointProviderTest {
    @Test
    fun wifiDirectSsidUsesTheComposedProductName() {
        assertEquals(
            "DIRECT-GP-Vehicle Projection",
            carLifeWifiDirectSsid("Vehicle Projection"),
        )
    }

    @Test
    fun wifiDirectBootstrapUsesTheCarLifeFourPointZeroFrequencyHint() {
        assertEquals(CarLifeWifiFrequency.GHZ_5, wifiDirectBootstrapFrequency())
    }

    @Test
    fun resolvesKnownFrequencyBeforeChannel() {
        assertEquals(
            CarLifeWifiFrequency.GHZ_2_4,
            carLifeWifiFrequency(frequencyMHz = 2_437, channel = 149),
        )
        assertEquals(
            CarLifeWifiFrequency.GHZ_5,
            carLifeWifiFrequency(frequencyMHz = 5_745, channel = 6),
        )
    }

    @Test
    fun fallsBackToKnownChannelAndKeepsUnknownBandUnspecified() {
        assertEquals(
            CarLifeWifiFrequency.GHZ_2_4,
            carLifeWifiFrequency(frequencyMHz = null, channel = 6),
        )
        assertEquals(
            CarLifeWifiFrequency.GHZ_5,
            carLifeWifiFrequency(frequencyMHz = null, channel = 149),
        )
        assertNull(carLifeWifiFrequency(frequencyMHz = null, channel = 0))
    }

    @Test
    fun retriesTransientSppConnectAndDisconnectFailures() {
        val connectFailure = WirelessBluetoothConnectException(
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            kind = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
            mayTryNextDevice = true,
            message = "connect failed",
        )

        assertTrue(shouldRetryWirelessCarLifeSpp(connectFailure, attempt = 1, remainingMillis = 10_000))
        assertTrue(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 2, remainingMillis = 10_000))
        assertTrue(
            shouldRetryWirelessCarLifeSpp(
                IOException("connection reset by peer"),
                attempt = 3,
                remainingMillis = 10_000,
            ),
        )
    }

    @Test
    fun doesNotRetryPermanentOrExhaustedSppFailures() {
        val notPaired = WirelessBluetoothConnectException(
            backend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
            kind = WirelessBluetoothFailureKind.DEVICE_NOT_PAIRED,
            mayTryNextDevice = true,
            message = "not paired",
        )

        assertFalse(shouldRetryWirelessCarLifeSpp(notPaired, attempt = 1, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(IOException("bad frame"), attempt = 1, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 6, remainingMillis = 10_000))
        assertFalse(shouldRetryWirelessCarLifeSpp(EOFException(), attempt = 1, remainingMillis = 1_000))
    }

    @Test
    fun sppRetryDelayUsesBoundedLinearBackoffAndTheRemainingDeadline() {
        assertEquals(1_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 1, remainingMillis = 20_000))
        assertEquals(3_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 3, remainingMillis = 20_000))
        assertEquals(5_000L, wirelessCarLifeSppRetryDelayMillis(attempt = 6, remainingMillis = 20_000))
        assertEquals(750L, wirelessCarLifeSppRetryDelayMillis(attempt = 4, remainingMillis = 750))
        assertEquals(0L, wirelessCarLifeSppRetryDelayMillis(attempt = 1, remainingMillis = 0))
    }
}
