package com.shilapi.xcertplay.airplay

import java.io.Closeable
import java.net.Socket
import java.math.BigInteger
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream

class CarPlayMediaEngineTest {
    @Test
    fun tunnelRelayStartsAfterSetupReplyAndReceivesSplitChunks() {
        val session = testSession()
        val engine = CarPlayMediaEngine(object : MediaSink {})
        var attached: BlockingDuplexByteStream? = null
        var calls = 0
        engine.setIapTunnelHandler { owner, stream ->
            assertTrue(owner === session)
            calls++
            attached = stream
            true
        }
        verifyPair(session)
        try {
            val response = requireNotNull(engine.onDataStream(session, mapOf(
                "clientTypeUUID" to IAP_DATASTREAM_UUID, "seed" to 7L,
            )))
            assertNull(attached)
            engine.onSetupResponseSent(session)
            engine.onSetupResponseSent(session)
            assertEquals(1, calls)
            val relay = requireNotNull(attached)
            val key = AirPlayCrypto.hkdfSha512(
                requireNotNull(session.sharedSecret), "DataStream-Salt7".toByteArray(),
                DATASTREAM_OUTPUT_KEY.toByteArray(), 32,
            )
            Socket(InetAddress.getByName("127.0.0.1"), response["dataPort"] as Int).use { socket ->
                socket.getOutputStream().write(encryptedFrame(key, commPackage(byteArrayOf(1, 2, 3, 4))))
                socket.getOutputStream().flush()
                assertTrue(relay.recv(2, 1_000)!!.contentEquals(byteArrayOf(1, 2)))
                assertTrue(relay.recv(8, 1_000)!!.contentEquals(byteArrayOf(3, 4)))
                assertNull(relay.recv(8, 10))
            }
            engine.onTeardown(session, 130)
            assertTrue(relay.recv(8, 10)!!.isEmpty())
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test
    fun teardownBeforeSetupReplyCancelsPendingRelay() {
        val session = testSession()
        val engine = CarPlayMediaEngine(object : MediaSink {})
        var calls = 0
        engine.setIapTunnelHandler { _, _ -> calls++; true }
        verifyPair(session)
        try {
            assertNotNull(engine.onDataStream(session, mapOf(
                "clientTypeUUID" to IAP_DATASTREAM_UUID, "seed" to 9L,
            )))
            engine.onTeardown(session, 130)
            engine.onSetupResponseSent(session)
            assertEquals(0, calls)
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test
    fun outboundIapUsesEventCommandAndRejectsSendAfterClose() {
        val session = testSession()
        val sent = mutableListOf<ByteArray>()
        val relay = AirPlayIapTunnelStream(session, IapTunnel(ByteArray(32))) { bytes, timeout ->
            assertEquals(10_000L, timeout)
            sent += bytes.copyOf()
            true
        }
        try {
            val port = relay.listen()
            Socket(InetAddress.getByName("127.0.0.1"), port).use {
                relay.send(byteArrayOf(7, 8))
                assertTrue(sent.single().contentEquals(byteArrayOf(7, 8)))
            }
            relay.close()
            org.junit.Assert.assertThrows(java.io.IOException::class.java) { relay.send(byteArrayOf(9)) }
        } finally {
            relay.close()
            session.close()
        }
    }

    @Test
    fun streamConnectionIdUsesUnsignedDecimalForHkdfSalt() {
        assertEquals("18446744073709551615", unsignedPlistDecimal(-1L))
        assertEquals(
            BigInteger("18446744073709551615"),
            unsignedPlistInteger(-1L),
        )
    }

    @Test
    fun screenStreamTeardownReportsInactive() {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val sink = object : MediaSink {
            override fun onScreenStreamActive(type: Int, active: Boolean) {
                events += type to active
            }
        }
        val session = testSession()

        try {
            val engine = CarPlayMediaEngine(sink)
            engine.onTeardown(session, 110)
            engine.onTeardown(session, 100)
        } finally {
            session.close()
        }

        assertEquals(listOf(110 to false), events)
    }

    @Test
    fun sessionCloseReportsAllScreenStreamsInactive() {
        val events = mutableListOf<Pair<Int, Boolean>>()
        val sink = object : MediaSink {
            override fun onScreenStreamActive(type: Int, active: Boolean) {
                events += type to active
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink)
        val streamsField = CarPlayMediaEngine::class.java.getDeclaredField("streams").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val streams = streamsField.get(engine) as
            MutableMap<CarPlayMediaEngine.StreamKey, Closeable>
        streams[CarPlayMediaEngine.StreamKey(session, 110)] = Closeable {}
        streams[CarPlayMediaEngine.StreamKey(session, 111)] = Closeable {}
        streams[CarPlayMediaEngine.StreamKey(session, 100)] = Closeable {}

        engine.onSessionClosed(session)
        session.close()

        assertEquals(setOf(110 to false, 111 to false), events.toSet())
        assertTrue(streams.isEmpty())
    }

    @Test
    fun dataStreamDeliversCommPayloadToSinkWhenRelayIsNotRegistered() {
        val received = LinkedBlockingQueue<ByteArray>()
        val sink = object : MediaSink {
            override fun onIapMessage(bytes: ByteArray) {
                received.offer(bytes)
            }
        }
        val session = testSession()
        val engine = CarPlayMediaEngine(sink)
        verifyPair(session)

        try {
            val seed = 7L
            val response = requireNotNull(
                engine.onDataStream(
                    session,
                    mapOf(
                        "clientTypeUUID" to IAP_DATASTREAM_UUID.lowercase(),
                        "seed" to seed,
                        "streamConnectionID" to -1L,
                    ),
                ),
            )
            val port = response["dataPort"] as Int
            assertEquals(130, response["type"])
            assertEquals(BigInteger("18446744073709551615"), response["streamConnectionID"])

            val key = AirPlayCrypto.hkdfSha512(
                requireNotNull(session.sharedSecret),
                "DataStream-Salt$seed".toByteArray(Charsets.US_ASCII),
                DATASTREAM_OUTPUT_KEY.toByteArray(Charsets.US_ASCII),
                32,
            )
            val payload = byteArrayOf(5, 4, 3, 2)
            Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
                socket.getOutputStream().write(encryptedFrame(key, commPackage(payload)))
                socket.getOutputStream().flush()
            }

            assertTrue(
                received.poll(1, TimeUnit.SECONDS)?.contentEquals(payload) == true,
            )
        } finally {
            engine.onTeardown(session, 130)
            session.close()
        }
    }

    @Test
    fun dataStreamRequiresCompletedPairVerify() {
        val session = testSession()
        val engine = CarPlayMediaEngine(object : MediaSink {})
        val clientEphemeral = AirPlayCrypto.x25519Generate()
        session.pairVerify.handle(
            Tlv8Codec.encode(
                listOf(
                    Tlv8Item(0x06, byteArrayOf(1)),
                    Tlv8Item(0x03, clientEphemeral.publicKey),
                ),
            ),
        )
        assertNotNull(session.sharedSecret)
        assertTrue(!session.isPairVerified)

        try {
            assertNull(
                engine.onDataStream(
                    session,
                    mapOf(
                        "clientTypeUUID" to IAP_DATASTREAM_UUID,
                        "seed" to 9L,
                    ),
                ),
            )
        } finally {
            session.close()
        }
    }

    private fun verifyPair(session: AirPlaySession) {
        val clientEphemeral = AirPlayCrypto.x25519Generate()
        val responseM2 = Tlv8Codec.decode(
            session.pairVerify.handle(
                Tlv8Codec.encode(
                    listOf(
                        Tlv8Item(0x06, byteArrayOf(1)),
                        Tlv8Item(0x03, clientEphemeral.publicKey),
                    ),
                ),
            ),
        )
        val serverEphemeral = requireNotNull(responseM2[0x03])
        val shared = AirPlayCrypto.x25519Shared(clientEphemeral.privateKey, serverEphemeral)
        val encryptionKey = AirPlayCrypto.hkdfSha512(
            shared,
            PAIR_VERIFY_ENCRYPT_SALT.toByteArray(Charsets.US_ASCII),
            PAIR_VERIFY_ENCRYPT_INFO.toByteArray(Charsets.US_ASCII),
        )
        val signature = AirPlayCrypto.ed25519Sign(
            CONTROLLER_KEYS.privateKey,
            concatBytes(
                clientEphemeral.publicKey,
                CONTROLLER_ID.toByteArray(Charsets.UTF_8),
                serverEphemeral,
            ),
        )
        val responseM4 = Tlv8Codec.decode(
            session.pairVerify.handle(
                Tlv8Codec.encode(
                    listOf(
                        Tlv8Item(0x06, byteArrayOf(3)),
                        Tlv8Item(
                            0x05,
                            AirPlayCrypto.chachaSeal(
                                encryptionKey,
                                AirPlayCrypto.nonceLabel(PAIR_VERIFY_M3_NONCE),
                                Tlv8Codec.encode(
                                    listOf(
                                        Tlv8Item(0x01, CONTROLLER_ID.toByteArray(Charsets.UTF_8)),
                                        Tlv8Item(0x0a, signature),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(4, responseM4[0x06]?.single()?.toInt())
        assertNotNull(session.sharedSecret)
        assertTrue(session.isPairVerified)
    }

    private fun commPackage(payload: ByteArray): ByteArray =
        ByteArray(PACKAGE_HEADER_BYTES + payload.size).also { packet ->
            writeU32Be(packet, 0, packet.size)
            packet[16] = 'c'.code.toByte()
            packet[17] = 'o'.code.toByte()
            packet[18] = 'm'.code.toByte()
            packet[19] = 'm'.code.toByte()
            payload.copyInto(packet, PACKAGE_HEADER_BYTES)
        }

    private fun encryptedFrame(key: ByteArray, plaintext: ByteArray): ByteArray {
        val header = byteArrayOf(
            (plaintext.size and 0xff).toByte(),
            ((plaintext.size ushr 8) and 0xff).toByte(),
        )
        return concatBytes(
            header,
            AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(0), plaintext, header),
        )
    }

    private fun writeU32Be(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun testSession(): AirPlaySession = AirPlaySession(
        socket = Socket(),
        config = AirPlayConfig(
            deviceName = "test",
            deviceId = "02:00:00:00:00:02",
            btMac = "02:00:00:00:00:01",
            sourceVersion = "1.0",
            main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
        ),
        identity = AirPlayIdentity.generate(),
        pairings = PairingStore().apply {
            save(CONTROLLER_ID, CONTROLLER_KEYS.publicKey)
        },
        mfi = null,
        listener = object : AirPlaySessionListener {},
        media = object : AirPlayMediaHandler {},
    )

    private companion object {
        const val IAP_DATASTREAM_UUID = "E9459FD0-BCAD-4C45-820F-1E72447EF2F2"
        const val DATASTREAM_OUTPUT_KEY = "DataStream-Output-Encryption-Key"
        const val PACKAGE_HEADER_BYTES = 32
        const val CONTROLLER_ID = "test-controller"
        const val PAIR_VERIFY_ENCRYPT_SALT = "Pair-Verify-Encrypt-Salt"
        const val PAIR_VERIFY_ENCRYPT_INFO = "Pair-Verify-Encrypt-Info"
        const val PAIR_VERIFY_M3_NONCE = "PV-Msg03"

        val CONTROLLER_KEYS = AirPlayCrypto.ed25519Generate()
    }
}
