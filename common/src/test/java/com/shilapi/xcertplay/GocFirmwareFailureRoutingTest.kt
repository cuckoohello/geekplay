package com.shilapi.xcertplay

import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.network.WirelessBluetoothBackendType
import com.shilapi.xcertplay.network.WirelessBluetoothFailureKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GocFirmwareFailureRoutingTest {
    @Test
    fun onlyRuntimeSppUuidFailureOffersFirmwareManagement() {
        assertTrue(
            shouldOfferE01GocFirmwareManagement(
                CarPlayStatus.Failed(
                    message = "wireless iap2-ready: UUID128 channel unavailable",
                    wirelessBackend = WirelessBluetoothBackendType.GOC,
                    wirelessFailure = WirelessBluetoothFailureKind.IAP2_READY,
                ),
            ),
        )
        assertFalse(
            shouldOfferE01GocFirmwareManagement(
                CarPlayStatus.Failed(
                    message = "wireless spp-connect: RFCOMM unavailable",
                    wirelessBackend = WirelessBluetoothBackendType.ANDROID_RFCOMM,
                    wirelessFailure = WirelessBluetoothFailureKind.TRANSPORT_CONNECT,
                ),
            ),
        )
        assertFalse(
            shouldOfferE01GocFirmwareManagement(
                CarPlayStatus.Failed("wireless spp-connect: untyped legacy failure"),
            ),
        )
        assertFalse(
            shouldOfferE01GocFirmwareManagement(CarPlayStatus.WaitingForWirelessSpp),
        )
    }
}
