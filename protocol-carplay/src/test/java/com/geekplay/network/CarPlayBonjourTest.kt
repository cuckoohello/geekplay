package com.geekplay.network

import com.geekplay.airplay.AirPlayConfig
import com.geekplay.airplay.AirPlayDisplayConfig
import com.geekplay.airplay.AirPlayIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.Inet6Address

class CarPlayBonjourTest {
    private val config = AirPlayConfig(
        deviceName = "geekplay",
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

    @Test
    fun airPlayTxtRecordsMatchTheConfiguredAccessory() {
        assertEquals(
            linkedMapOf(
                "deviceid" to "02:00:00:00:00:02",
                "features" to "0x5653aee2,0x61",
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
    fun discoveryAndInfoUseTheSameFeaturesWithAndWithoutBluetoothAudio() {
        for (bluetoothAudio in listOf(false, true)) {
            val selected = config.copy(disableAudioOutput = bluetoothAudio)
            val txt = CarPlayBonjourProtocol.airPlayTxtRecords(selected, identity)
            val parts = txt.getValue("features").split(',').map { it.removePrefix("0x").toLong(16) }
            val features = parts[0] or (parts[1] shl 32)
            assertEquals(com.geekplay.airplay.AirPlayInfoPlist.build(selected)["features"], features)
            assertEquals(if (bluetoothAudio) 0L else 0x4500a00L, features and 0x10004540a00L)
        }
    }

    @Test
    fun connectProbeRequestMatchesExactRequestLineAndHeaders() {
        assertEquals(
            "GET /ctrl-int/1/connect HTTP/1.1\r\n" +
                "Host: [fe80::1]:7000\r\n" +
                "User-Agent: AirPlay/366.0\r\n" +
                "AirPlay-Receiver-Device-ID: 2199023255554\r\n" +
                "Connection: close\r\n" +
                "\r\n",
            CarPlayBonjourProtocol.connectProbeRequest(
                host = "fe80::1%wlan0",
                port = 7000,
                sourceVersion = "366.0",
                deviceId = "02:00:00:00:00:02",
            ),
        )
    }

    @Test
    fun receiverHeaderUsesTheWholeUnsignedMacValueAndRejectsInvalidIds() {
        val request = CarPlayBonjourProtocol.connectProbeRequest("127.0.0.1", 7000, "1", "ff:ff:ff:ff:ff:ff")
        assertEquals("281474976710655", request.substringAfter("AirPlay-Receiver-Device-ID: ").substringBefore("\r\n"))
        for (id in listOf("", "010203", "zz:00:00:00:00:00", "010203040506\r\n")) {
            assertThrows(IllegalArgumentException::class.java) {
                CarPlayBonjourProtocol.connectProbeRequest("127.0.0.1", 7000, "1", id)
            }
        }
    }

    @Test
    fun probeOnlyBindsACompatibleLocalAddress() {
        val v4 = InetAddress.getByName("192.168.1.1")
        val v6 = InetAddress.getByName("fe80::1")
        assertEquals(v4, probeBindAddress(v4, InetAddress.getByName("192.168.1.2")))
        assertEquals(v6, probeBindAddress(v6, InetAddress.getByName("fe80::2")))
        assertNull(probeBindAddress(v4, v6))
        assertNull(probeBindAddress(v6, v4))
        assertNull(probeBindAddress(null, v4))
    }

    @Test
    fun eachInterfaceDiscoveryUsesItsOwnFamilyAndLocalIpv6Scope() {
        val v4 = InetAddress.getByName("192.168.49.1")
        val v6 = Inet6Address.getByAddress(null, InetAddress.getByName("fe80::1").address, 8)
        val peer4 = InetAddress.getByName("192.168.49.2")
        val peer6 = InetAddress.getByName("fe80::2")
        val peers = listOf(peer6, peer4)
        assertEquals(peer4, interfaceBonjourPeerAddress(v4, peers))
        val scoped = interfaceBonjourPeerAddress(v6, peers) as Inet6Address
        assertEquals(peer6, scoped)
        assertEquals(8, scoped.scopeId)
        assertEquals(v6, probeBindAddress(v6, scoped))
        assertNull(interfaceBonjourPeerAddress(v4, listOf(peer6)))
        assertNull(interfaceBonjourPeerAddress(v6, listOf(peer4)))
        assertNull(interfaceBonjourPeerAddress(v6, listOf(InetAddress.getByName("::1"))))
    }
}
