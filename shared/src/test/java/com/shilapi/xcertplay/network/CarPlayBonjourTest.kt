package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CarPlayBonjourTest {
    @Test
    fun diagnosticsKeepDiscoveryOutcomeWithoutPhoneIdentifiers() {
        val endpoint = CarPlayBonjourEndpoint(
            serviceName = "Private iPhone",
            host = "192.168.43.25",
            port = 7000,
            bluetoothId = "AA:BB:CC:DD:EE:FF",
        )

        assertEquals(
            "control resolved family=IPv4 port=7000",
            CarPlayBonjourEvent.Resolved(endpoint).diagnosticSummary(),
        )
        assertEquals(
            "control probe attempts=2 status=200 error=none",
            CarPlayBonjourEvent.Probed(endpoint, 2, "HTTP/1.1 200 Private iPhone", null)
                .diagnosticSummary(),
        )

        val failed = CarPlayBonjourEvent.Probed(
            endpoint,
            3,
            null,
            IOException("Private iPhone 192.168.43.25"),
        ).diagnosticSummary()
        assertEquals("control probe attempts=3 status=none error=IOException", failed)
        assertFalse(failed.contains("Private iPhone"))
        assertFalse(failed.contains("192.168.43.25"))
    }

    @Test
    fun airPlayTxtRecordsMatchReceiverIdentity() {
        assertEquals(
            linkedMapOf(
                "deviceid" to "02:00:00:00:00:02",
                "features" to "0x44540380,0x61",
                "flags" to "0x4",
                "model" to "LIVI",
                "srcvers" to "366.0",
                "protovers" to "1.1",
                "pi" to "pairing-1",
                "pk" to "0123ab",
            ),
            CarPlayBonjourProtocol.airPlayTxtRecords(config, identity),
        )
    }

    @Test
    fun connectProbeRequestUsesTheUnscopedIpv6HostHeader() {
        assertEquals(
            "GET /ctrl-int/1/connect HTTP/1.1\r\n" +
                "Host: [fe80::1]:7000\r\n" +
                "User-Agent: AirPlay/366.0\r\n" +
                "AirPlay-Receiver-Device-ID: 020000000002\r\n" +
                "Connection: close\r\n\r\n",
            CarPlayBonjourProtocol.connectProbeRequest(
                host = "fe80::1%ap0",
                port = 7000,
                sourceVersion = "366.0",
                deviceId = "02:00:00:00:00:02",
            ),
        )
    }

    private val config = AirPlayConfig(
        deviceName = "xcertplay",
        deviceId = "02:00:00:00:00:02",
        btMac = "02:00:00:00:00:02",
        sourceVersion = "366.0",
        main = AirPlayDisplayConfig(widthPixels = 1280, heightPixels = 720),
        model = "LIVI",
    )
    private val identity = AirPlayIdentity(
        privateKey = ByteArray(32),
        publicKey = byteArrayOf(0x01, 0x23, 0xab.toByte()),
        pairingId = "pairing-1",
    )
}
