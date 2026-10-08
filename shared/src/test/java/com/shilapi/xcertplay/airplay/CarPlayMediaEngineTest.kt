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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayMediaEngineTest {
    @Test(timeout = 10_000)
    fun audioUsesSessionTypeAndPurposeForDeliveryFeedbackAndTeardown() {
        val first = testSession()
        val second = testSession()
        val received = LinkedBlockingQueue<Pair<AudioStreamId, Int>>()
        val stopped = mutableListOf<AudioStreamId>()
        val sink = object : MediaSink {
            override fun onAudioPayload(id: AudioStreamId, format: AudioFormat, payload: ByteArray, sample: Int) {
                received.offer(id to sample)
            }
            override fun onAudioStopped(id: AudioStreamId) { stopped += id }
        }
        val engine = CarPlayMediaEngine(sink)
        verifyPair(first)
        verifyPair(second)
        fun setup(session: AirPlaySession, type: Int, purpose: String, connection: Long): Int =
            requireNotNull(engine.onAudio(session, type, mapOf(
                "audioType" to purpose, "streamConnectionID" to connection, "audioFormat" to 0x8000L,
            )))["dataPort"] as Int
        try {
            val music = setup(first, 100, " MeDia ", 1)
            val guidance = setup(first, 100, "alert", 2)
            val high = setup(first, 102, "media", 3)
            val newer = setup(second, 100, "media", 4)
            assertTrue(stopped.isEmpty())
            for ((port, purpose, connection) in listOf(
                Triple(music, "media", 1L), Triple(guidance, "alert", 2L), Triple(high, "media", 3L),
            )) {
                sendAudio(first, port, connection, connection.toInt())
                val actual = received.poll(2, TimeUnit.SECONDS)
                assertEquals(AudioStreamId(first, if (port == high) 102 else 100, purpose), actual?.first)
                assertEquals(connection.toInt(), actual?.second)
            }
            assertEquals(3, (engine.onFeedback(first)!!["streams"] as List<*>).size)
            assertEquals(1, (engine.onFeedback(second)!!["streams"] as List<*>).size)

            engine.onTeardown(first, 100)
            assertEquals(setOf(AudioStreamId(first, 100, "media"), AudioStreamId(first, 100, "alert")),
                stopped.toSet())
            assertEquals(1, (engine.onFeedback(first)!!["streams"] as List<*>).size)
            sendAudio(first, high, 3, 7)
            assertEquals(7, received.poll(2, TimeUnit.SECONDS)?.second)
            engine.onSessionClosed(first)
            engine.onSessionClosed(first)
            assertEquals(3, stopped.size)
            assertNull(engine.onFeedback(first))
            sendAudio(second, newer, 4, 8)
            assertEquals(AudioStreamId(second, 100, "media") to 8, received.poll(2, TimeUnit.SECONDS))
            assertEquals(1, (engine.onFeedback(second)!!["streams"] as List<*>).size)
        } finally {
            engine.onSessionClosed(first)
            engine.onSessionClosed(second)
            first.close()
            second.close()
        }
        assertEquals(4, stopped.size)
    }

    @Test(timeout = 10_000)
    fun replacingOneAudioPurposePreservesOtherPurposesAndRejectsInvalidSetup() {
        val session = testSession()
        verifyPair(session)
        val stopped = mutableListOf<AudioStreamId>()
        val received = LinkedBlockingQueue<Pair<AudioStreamId, Int>>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onAudioStopped(id: AudioStreamId) { stopped += id }
            override fun onAudioPayload(id: AudioStreamId, format: AudioFormat, payload: ByteArray, sample: Int) {
                received.offer(id to sample)
            }
        })
        fun setup(purpose: String?, connection: Long): Int =
            requireNotNull(engine.onAudio(session, 100, mapOf(
                "audioType" to purpose, "streamConnectionID" to connection,
            )))["dataPort"] as Int
        try {
            val original = setup("media", 1)
            val navigation = setup(null, 2)
            sendAudio(session, original, 1, 10)
            assertEquals(10, received.poll(2, TimeUnit.SECONDS)?.second)
            val replacement = setup("MEDIA", 3)
            assertEquals(listOf(AudioStreamId(session, 100, "media")), stopped)
            assertNull(engine.onAudio(session, 100, mapOf("audioType" to "media")))
            sendAudio(session, replacement, 3, 11)
            assertEquals(AudioStreamId(session, 100, "media") to 11, received.poll(2, TimeUnit.SECONDS))
            sendAudio(session, navigation, 2, 12)
            assertEquals(AudioStreamId(session, 100, "default") to 12, received.poll(2, TimeUnit.SECONDS))
            assertEquals(2, (engine.onFeedback(session)!!["streams"] as List<*>).size)
        } finally { engine.onSessionClosed(session); session.close() }
        assertEquals(3, stopped.size)
    }

    @Test(timeout = 10_000)
    fun microphoneUplinksFollowEachAudioPurposeAndStopWithTheirSession() {
        java.net.ServerSocket(0).use { server ->
            Socket("127.0.0.1", server.localPort).use { phone ->
                val session = testSession(server.accept())
                verifyPair(session)
                val started = LinkedBlockingQueue<Pair<AudioStreamId, MicrophoneConfig>>()
                val stopped = mutableListOf<AudioStreamId>()
                val engine = CarPlayMediaEngine(object : MediaSink {
                    override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
                        started.offer(id to config)
                    }
                    override fun onMicrophoneStopped(id: AudioStreamId) { stopped += id }
                }, microphoneEnabled = true)
                try {
                    listOf("telephony", "speechRecognition").forEachIndexed { index, purpose ->
                        val connection = index + 1L
                        val reply = engine.onAudio(session, 100, mapOf(
                            "audioType" to purpose, "streamConnectionID" to connection,
                            "audioFormat" to 0x10L, "dataPort" to 6000,
                        ))!!
                        sendAudio(session, reply["dataPort"] as Int, connection, index)
                        val actual = started.poll(2, TimeUnit.SECONDS)!!
                        assertEquals(AudioStreamId(session, 100, purpose.lowercase()), actual.first)
                        assertEquals(6000, actual.second.port)
                        assertEquals(16_000, actual.second.sampleRate)
                    }
                    assertTrue(stopped.isEmpty())
                    engine.onSessionClosed(session)
                    assertEquals(setOf("telephony", "speechrecognition"), stopped.map { it.audioType }.toSet())
                    engine.onSessionClosed(session)
                    assertEquals(2, stopped.size)
                } finally { engine.onSessionClosed(session); session.close() }
            }
        }
    }

    private fun sendAudio(session: AirPlaySession, port: Int, connection: Long, sample: Int) {
        val key = AirPlayCrypto.hkdfSha512(requireNotNull(session.sharedSecret),
            "DataStream-Salt$connection".toByteArray(), DATASTREAM_OUTPUT_KEY.toByteArray(), 32)
        val header = ByteArray(12).also { writeU32Be(it, 4, sample) }
        val wire = header + AirPlayCrypto.chachaSeal(key, ByteArray(12), byteArrayOf(1, 2),
            header.copyOfRange(4, 12)) + ByteArray(8)
        java.net.DatagramSocket().use {
            it.send(java.net.DatagramPacket(wire, wire.size, InetAddress.getByName("::1"), port))
        }
    }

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

    private fun testSession(socket: Socket = Socket()): AirPlaySession = AirPlaySession(
        socket = socket,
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
