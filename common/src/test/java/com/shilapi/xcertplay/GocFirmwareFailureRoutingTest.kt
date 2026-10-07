package com.shilapi.xcertplay

import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.carlife.CarLifeTransport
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

    @Test
    fun onlyWifiDirectGocSppFailureOffersCarLifeRepair() {
        val gocFailure = CarLifeStatus.Failed(
            CarLifeFailure(CarLifeFailureKind.GOC_SPP_UNAVAILABLE, "SPP unavailable"),
        )
        assertTrue(
            shouldOfferE01GocRepair(
                CarLifeTransport.WIFI_DIRECT,
                gocFailure,
            ),
        )
        assertFalse(
            shouldOfferE01GocRepair(
                CarLifeTransport.WIFI_HOTSPOT,
                gocFailure,
            ),
        )
        assertFalse(
            shouldOfferE01GocRepair(
                CarLifeTransport.WIFI_DIRECT,
                CarLifeStatus.Failed(
                    CarLifeFailure(
                        CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED,
                        "Bluetooth profiles are disconnected",
                    ),
                ),
            ),
        )
    }
}
