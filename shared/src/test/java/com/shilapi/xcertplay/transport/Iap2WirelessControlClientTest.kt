package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.iap2.message.Iap2WirelessMessages
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import com.shilapi.xcertplay.iap2.wire.Iap2Parameter
import com.shilapi.xcertplay.iap2.wire.Iap2ParameterList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class Iap2WirelessControlClientTest {
    @Test(timeout = 10_000)
    fun readyControlCanReplyAndForwardAfterTheBringUpDeadline() {
        val accessory = MemoryStream()
        val phone = MemoryStream()
        accessory.peer = phone
        phone.peer = accessory
        val session = Iap2Session.openWireless(accessory)
        val peer = Iap2Session.openTunnel(phone)
        try {
            assertTrue(peer.awaitReady(2_000))
            peer.send(Iap2Frame(0x1d02, byteArrayOf()))
            peer.send(Iap2Frame(0xaa05, byteArrayOf()))
            val client = Iap2WirelessControlClient(session, authentication())
            assertThrows(ControlObserved::class.java) {
                client.run(
                    identification(), endpoint(), bringUpTimeoutMillis = 1_000,
                    onReady = {
                        Thread.sleep(1_100)
                        peer.send(Iap2Frame(0x4300, byteArrayOf()))
                        peer.send(Iap2Frame(0x1234, byteArrayOf()))
                    },
                    onIncoming = {
                        assertEquals(0x1234, it.messageId)
                        throw ControlObserved()
                    },
                )
            }
            val replies = mutableListOf<Int>()
            while (0x4301 !in replies) {
                replies += requireNotNull(peer.recv(1_000)).messageId
            }
            assertTrue(0x4301 in replies)
        } finally {
            session.close()
            peer.close()
        }
    }

    @Test(timeout = 5_000)
    fun anUnresponsivePhoneStillTimesOutDuringBringUp() {
        val stream = MemoryStream().apply { peer = this }
        Iap2Session.openWireless(stream).use { session ->
            assertThrows(IphoneUsbException.TimedOut::class.java) {
                Iap2WirelessControlClient(session, authentication()).run(
                    identification(), endpoint(), bringUpTimeoutMillis = 50,
                )
            }
        }
    }

    @Test(timeout = 10_000)
    fun aNewControlLinkContinuesTheRecordedLocationRequestWithoutAnotherStart() {
        val request = Iap2LocationRequest()
        var providerStopped = false
        val provider = object : Iap2LocationProvider {
            override fun start() = true
            override fun stop() { providerStopped = true }
            override fun latestNmea() = "\$GPGGA,test"
        }
        for (wifi in listOf(false, true)) {
            val accessory = MemoryStream()
            val phone = MemoryStream()
            accessory.peer = phone
            phone.peer = accessory
            Iap2Session.openWireless(accessory).use { session ->
                Iap2Session.openTunnel(phone).use { peer ->
                    assertTrue(peer.awaitReady(2_000))
                    peer.send(Iap2Frame(0x1d02, byteArrayOf()))
                    peer.send(Iap2Frame(0xaa05, byteArrayOf()))
                    assertThrows(ControlObserved::class.java) {
                        Iap2WirelessControlClient(session, authentication()).run(
                            identification(), endpoint(),
                            locationProvider = provider,
                            locationRequest = request,
                            continueLocationRequest = wifi,
                            onReady = {
                                if (!wifi) peer.send(
                                    Iap2Frame(Iap2LocationMessages.START_LOCATION_INFORMATION, byteArrayOf()),
                                )
                                peer.send(Iap2Frame(0x1234, byteArrayOf()))
                            },
                            onIncoming = { throw ControlObserved() },
                        )
                    }
                    val received = mutableListOf<Iap2Frame>()
                    do {
                        val frame = peer.recv(200) ?: break
                        received += frame
                    } while (true)
                    assertEquals(1, received.count { it.messageId == Iap2LocationMessages.LOCATION_INFORMATION })
                    assertEquals(emptySet<Int>(), request.components)
                }
            }
        }
        assertFalse("The caller retains provider ownership across handoff", providerStopped)
    }

    private class ControlObserved : RuntimeException()

    private class MemoryStream : BlockingDuplexByteStream {
        lateinit var peer: MemoryStream
        private val incoming = LinkedBlockingQueue<ByteArray>()
        @Volatile private var closed = false
        override fun send(data: ByteArray) { peer.incoming.offer(data.copyOf()) }
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? =
            if (closed) byteArrayOf() else incoming.poll(timeoutMillis, TimeUnit.MILLISECONDS)
        override fun close() {
            closed = true
            incoming.offer(byteArrayOf())
        }
    }

    private fun authentication() = Iap2MfiAuthenticationClient(object : MfiAuthenticator {
        override fun protocolMajor() = 3
        override fun readCertificate(maximumOutputLength: Int) = byteArrayOf(1, 2, 3)
        override fun signChallenge(challenge: ByteArray) = byteArrayOf(4, 5, 6)
    })

    private fun identification() = Iap2IdentificationConfig(
        "test", "test", "test", "test", "1", "1",
        wireless = Iap2WirelessIdentification("AA:BB:CC:DD:EE:FF", "LIVI"),
    )

    @Test
    fun accessoryWiFiConfigurationMatchesLiviVector() {
        val frame = Iap2WirelessControlClient.accessoryWiFiConfiguration(endpoint())

        assertEquals(
            "404000275703000900014c49564900000e00027365637265743132330000050003030005000424",
            frame.encodedFrame().hex(),
        )
    }

    @Test
    fun carPlayStartSessionMatchesLiviWirelessVector() {
        val frame = Iap2WirelessControlClient.carPlayStartSession(endpoint())

        assertEquals(
            "40400060430100350001000900004c49564900000e000173656372657431323300000500022400100003" +
                "3139322e3136382e322e31000005000403000800020000c000000a00036465762d3100000b000461" +
                "61626263630000080005312e3000",
            frame.encodedFrame().hex(),
        )
    }

    @Test
    fun wirelessIdentificationAdvertisesTransportComponentsWithoutUsbHost() {
        val config = Iap2IdentificationConfig(
            name = "LIVI",
            modelIdentifier = "LIVI",
            manufacturer = "LIVI",
            serialNumber = "0123456",
            firmwareVersion = "1.0.0",
            hardwareVersion = "1.0",
            wireless = Iap2WirelessIdentification(
                bluetoothMac = "AA:BB:CC:DD:EE:FF",
                ssid = "LIVI",
            ),
        )
        val parameters = parameters(
            Iap2IdentificationClient.identificationInformation(config).payload,
        )

        assertNull(parameters.firstOrNull { it.id == 16 })
        assertArrayEquals(byteArrayOf(0), parameters.single { it.id == 8 }.payload)

        val bluetooth = parameters(parameters.single { it.id == 17 }.payload)
        assertEquals("blue\u0000", bluetooth.single { it.id == 1 }.payload.decodeToString())
        assertArrayEquals(
            byteArrayOf(0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte()),
            bluetooth.single { it.id == 3 }.payload,
        )

        val wireless = parameters(parameters.single { it.id == 24 }.payload)
        assertEquals("LIVI\u0000", wireless.single { it.id == 1 }.payload.decodeToString())

        val sent = u16Values(parameters.single { it.id == 6 }.payload)
        val received = u16Values(parameters.single { it.id == 7 }.payload)
        assertTrue(0x5703 in sent)
        assertTrue(0x4301 in sent)
        assertFalse(0xae03 in sent)
        assertTrue(0x4300 in received)
        assertTrue(0x4e0d in received)
        assertTrue(0x4e0e in received)
        assertTrue(0x5702 in received)
    }

    @Test
    fun wirelessCarPlayUpdateReadsBooleanAvailability() {
        val frame = Iap2Frame(
            0x4e0d,
            Iap2ParameterList.of(Iap2Parameter(0, byteArrayOf(1))).encode(),
        )

        assertTrue(Iap2WirelessMessages.wirelessCarPlayAvailability(frame))
    }

    @Test
    fun wiredIdentificationKeepsCarPlayStartSessionDeclaration() {
        val config = Iap2IdentificationConfig(
            name = "wired",
            modelIdentifier = "wired",
            manufacturer = "test",
            serialNumber = "1",
            firmwareVersion = "1.0",
            hardwareVersion = "1.0",
        )
        val parameters = parameters(
            Iap2IdentificationClient.identificationInformation(
                config,
                usbHostInterfaceNumber = 4,
            ).payload,
        )

        assertTrue(0x4301 in u16Values(parameters.single { it.id == 6 }.payload))
        assertTrue(0x4300 in u16Values(parameters.single { it.id == 7 }.payload))
    }

    private fun endpoint(): Iap2WirelessCarPlayEndpoint = Iap2WirelessCarPlayEndpoint(
        ssid = "LIVI",
        passphrase = "secret123",
        channel = 36,
        security = Iap2WirelessSecurity.WPA3_TRANSITION,
        ipAddresses = listOf("192.168.2.1"),
        airPlayPort = 49152,
        deviceIdentifier = "dev-1",
        publicKey = "aabbcc",
        sourceVersion = "1.0",
    )

    private fun u16Values(bytes: ByteArray): List<Int> =
        List(bytes.size / 2) { index ->
            ((bytes[index * 2].toInt() and 0xff) shl 8) or (bytes[index * 2 + 1].toInt() and 0xff)
        }

    private fun parameters(bytes: ByteArray) = Iap2ParameterList.parse(bytes).asList()

    private fun ByteArray.hex(): String =
        joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
}
