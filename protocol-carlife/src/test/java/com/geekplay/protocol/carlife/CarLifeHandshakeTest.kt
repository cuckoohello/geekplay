package com.geekplay.protocol.carlife

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeHandshakeTest {
    @Test
    fun handshakeProducesVerifiedEncryptedSequenceAndFirstVideoProof() {
        val handshake = handshake()
        val commands = mutableListOf<Int>()
        val authenticated = authenticate(handshake, commands)
        assertEquals(listOf(
            CarLifeService.HU_PROTOCOL_VERSION, CarLifeService.HU_STATISTICS,
            CarLifeService.HU_DEVICE_INFO, CarLifeService.HU_PHONE_CHALLENGE,
            CarLifeService.HU_VERIFIED_PHONE_RESULT, CarLifeService.HU_DEVICE_INFO,
            CarLifeService.HU_RECEIVER_IDENTIFIER, CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
            CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
            CarLifeService.HU_CONTENT_PUBLIC_KEY, CarLifeService.HU_CONTENT_KEY_ACK,
            CarLifeService.HU_CONTENT_ENCRYPTION_READY,
            CarLifeService.VIDEO_ENCODER_INIT,
        ), commands)
        assertEquals(listOf(CarLifeHandshakeEvent.Progress(70), CarLifeHandshakeEvent.Established), authenticated.events)
        assertTrue(handshake.established)
        val video = CarLifeVideoEncoderInfo(1280, 720, 30)
        val initialized = handshake.accept(command(CarLifeService.VIDEO_ENCODER_INIT_DONE, CarLifeProtoCodec.encode(video)))
        assertEquals(listOf(CarLifeHandshakeEvent.VideoInitialized(video)), initialized.events)
        val frame = CarLifeFrame(CarLifeChannel.VIDEO, CarLifeService.VIDEO_DATA, byteArrayOf(0, 0, 0, 1, 0x65))
        assertEquals(listOf(CarLifeHandshakeEvent.FirstVideoPacket), handshake.accept(frame).events)
        assertTrue(handshake.accept(frame).events.isEmpty())
        assertEquals(CarLifeHandshakeState.STREAMING, handshake.state)
        handshake.close()
    }

    @Test
    fun deviceInformationBeforeVersionMatchIsRetainedButDoesNotStartAuthenticationEarly() {
        val handshake = handshake()
        handshake.start()
        assertTrue(handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO,
            CarLifeProtoCodec.encode(CarLifeTestPhone().info))).frames.isEmpty())
        val matched = handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        assertEquals(listOf(CarLifeService.HU_STATISTICS, CarLifeService.HU_DEVICE_INFO,
            CarLifeService.HU_PHONE_CHALLENGE), matched.frames.map { it.serviceType })
        assertEquals("2.0;$CHALLENGE", CarLifeProtoCodec.decodeAuthenticationText(matched.frames.last().payload))
        handshake.close()
    }

    @Test
    fun featureRequestCannotBypassProofAndCurrentFeatureValuesArePreserved() {
        var current = CarLifeFeatureConfigList(listOf(CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 0)))
        val handshake = CarLifeHandshake(config().copy(featureConfigProvider = { current }), { CHALLENGE })
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        val initialFeature = handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST))
        assertEquals(0, CarLifeProtoCodec.decodeFeatureConfigList(initialFeature.frames.single().payload)
            .features.single { it.key == "CONTENT_ENCRYPTION" }.value)
        assertFalse(handshake.established)
        authenticate(handshake)
        fun features() = CarLifeProtoCodec.decodeFeatureConfigList(
            handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST)).frames.single().payload)
        assertEquals(0, features().features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value)
        current = current.copy(features = listOf(CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 1)))
        assertEquals(1, features().features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value)
        assertEquals(1, features().features.single { it.key == "CONTENT_ENCRYPTION" }.value)
        handshake.close()
    }

    @Test
    fun gpsCapabilityAndSubscriptionControlsDoNotChangeHandshakeState() {
        val handshake = handshake()
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        val response = handshake.accept(command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST))
        assertEquals(listOf(CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE), response.frames.map { it.serviceType })
        assertArrayEquals(hex("0801120408001001"), response.frames.single().payload)
        assertEquals(listOf(CarLifeHandshakeEvent.GpsReportingChanged(true)), handshake.accept(
            command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, hex("080010011800"))).events)
        assertEquals(listOf(CarLifeHandshakeEvent.GpsReportingChanged(false)), handshake.accept(
            command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP, hex("080010011800"))).events)
        assertEquals(CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION, handshake.state)
        handshake.close()
    }

    @Test
    fun disabledGpsReportsNoCapabilityAndIgnoresSubscriptionControls() {
        val handshake = CarLifeHandshake(config(false), { CHALLENGE })
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        val response = handshake.accept(command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST))
        assertArrayEquals(hex("0800"), response.frames.single().payload)
        for (type in listOf(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP)) {
            assertTrue(handshake.accept(command(type, hex("080010011800"))).events.isEmpty())
        }
        handshake.close()
    }

    @Test
    fun phoneGoToDesktopCommandRequestsHostUiWithoutChangingProtocolState() {
        val handshake = handshake()
        authenticate(handshake)
        val state = handshake.state

        val output = handshake.accept(command(CarLifeService.MOBILE_GO_TO_DESKTOP))

        assertTrue(output.frames.isEmpty())
        assertEquals(listOf(CarLifeHandshakeEvent.HostUiRequested), output.events)
        assertEquals(state, handshake.state)
        handshake.close()
    }

    @Test
    fun unsupportedOrMalformedCarDataControlsAreIgnored() {
        val handshake = handshake()
        handshake.start()
        for (payload in listOf(hex("0801"), ByteArray(0))) {
            assertTrue(handshake.accept(command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, payload)).events.isEmpty())
        }
        handshake.close()
    }

    @Test
    fun duplicateDeviceInformationDoesNotRestartAuthenticationOrChangeCipher() {
        val handshake = handshake()
        authenticate(handshake)
        val ready = handshake.state
        assertTrue(handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO,
            CarLifeProtoCodec.encode(CarLifeDeviceInfo(brand = "another phone")))).frames.isEmpty())
        assertEquals(ready, handshake.state)
        val video = CarLifeVideoEncoderInfo(1920, 720, 0)
        assertEquals(listOf(CarLifeHandshakeEvent.VideoInitialized(video)), handshake.accept(
            command(CarLifeService.VIDEO_ENCODER_INIT_DONE, CarLifeProtoCodec.encode(video))).events)
        handshake.close()
    }

    @Test
    fun videoInitializationCannotBypassAuthenticationAndLegacySuccessKeepsPlaintext() {
        val handshake = handshake()
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        assertTrue(handshake.accept(command(CarLifeService.VIDEO_ENCODER_INIT_DONE,
            CarLifeProtoCodec.encode(CarLifeVideoEncoderInfo(1920, 720, 30)))).events.isEmpty())
        val authenticated = handshake.accept(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
        assertEquals(listOf(CarLifeService.HU_AUTHENTICATION_RESULT_ACK, CarLifeService.VIDEO_ENCODER_INIT),
            authenticated.frames.map { it.serviceType })
        assertFalse(handshake.contentEncryptionEnabled)
        assertTrue(handshake.established)
        assertEquals(CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION, handshake.state)
        handshake.close()
    }

    @Test
    fun latePhoneProofAfterEarlyEligibilityIsAcknowledgedWithoutFailing() {
        val handshake = handshake()
        val phone = CarLifeTestPhone()
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        val device = handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO,
            CarLifeProtoCodec.encode(phone.info)))
        val challenge = CarLifeProtoCodec.decodeAuthenticationText(
            device.frames.single { it.serviceType == CarLifeService.HU_PHONE_CHALLENGE }.payload,
        ).removePrefix("2.0;")

        val early = handshake.accept(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
        assertTrue(CarLifeHandshakeEvent.Established in early.events)
        assertTrue(handshake.established)

        val late = handshake.accept(command(
            CarLifeService.MOBILE_AUTHENTICATION_RESPONSE,
            CarLifeProtoCodec.encodeAuthenticationText(phone.proof(challenge)),
        ))
        assertEquals(listOf(CarLifeService.HU_VERIFIED_PHONE_RESULT), late.frames.map { it.serviceType })
        assertTrue(handshake.established)
        handshake.close()
    }

    @Test
    fun rejectedVersionAndPhoneProofBecomeTypedTerminalEvents() {
        val wrongVersion = handshake()
        wrongVersion.start()
        assertEquals(listOf(CarLifeHandshakeEvent.VersionUnsupported), wrongVersion.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 0))).events)
        assertEquals(CarLifeHandshakeState.FAILED, wrongVersion.state)
        wrongVersion.close()
        val handshake = handshake()
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(CarLifeTestPhone().info)))
        val rejected = handshake.accept(command(CarLifeService.MOBILE_AUTHENTICATION_RESPONSE,
            CarLifeProtoCodec.encodeAuthenticationText("0".repeat(32))))
        assertEquals(listOf(CarLifeService.HU_VERIFIED_PHONE_RESULT), rejected.frames.map { it.serviceType })
        assertArrayEquals(byteArrayOf(8, 0), rejected.frames.single().payload)
        assertTrue(rejected.events.single() is CarLifeHandshakeEvent.AuthenticationFailed)
        assertEquals(CarLifeHandshakeState.FAILED, handshake.state)
        assertTrue(handshake.accept(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1))).events.isEmpty())
        handshake.close()
    }

    @Test
    fun encryptionReadyAndWrappedKeyRequireACompletedExchange() {
        val handshake = handshake()
        handshake.start()
        val failure = assertThrows(CarLifeConnectionException::class.java) {
            handshake.accept(command(CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY))
        }
        assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
        assertFalse(handshake.established)
        handshake.close()
    }

    @Test
    fun nonemptyEncryptionReadyDoesNotEstablishTheSession() {
        val handshake = handshake()
        try {
            val failure = assertThrows(CarLifeConnectionException::class.java) {
                authenticate(handshake, encryptionReadyPayload = byteArrayOf(8, 0))
            }
            assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
            assertFalse(handshake.established)
        } finally { handshake.close() }
    }

    @Test
    fun proofAuthenticationSupportsBothContentFlagsAndMissingFlagWithoutKeyExchange() {
        for (flag in listOf(0, 1, null)) {
            val handshake = handshake()
            val commands = mutableListOf<Int>()
            val phone = CarLifeTestPhone(contentEncryption = flag)
            try {
                authenticate(handshake, commands, peer = phone)
                assertTrue(handshake.established)
                assertEquals(flag == 1, handshake.contentEncryptionEnabled)
                assertEquals(flag == 1, CarLifeService.HU_CONTENT_PUBLIC_KEY in commands)
                assertEquals(flag == 1, CarLifeService.HU_CONTENT_ENCRYPTION_READY in commands)
            } finally { handshake.close() }
        }
    }

    @Test
    fun zeroReportingPeerNeverReceivesAnUnnegotiatedEncryptionRequest() {
        val handshake = handshake()
        val peer = CarLifeTestPhone(contentEncryption = 0)
        val pending = java.util.ArrayDeque(handshake.start().frames)
        val contentRequests = mutableListOf<Int>()
        try {
            while (pending.isNotEmpty()) {
                val outgoing = pending.removeFirst()
                if (outgoing.serviceType == CarLifeService.HU_FEATURE_CONFIG_RESPONSE) {
                    contentRequests += CarLifeProtoCodec.decodeFeatureConfigList(outgoing.payload)
                        .features.single { it.key == "CONTENT_ENCRYPTION" }.value
                }
                peer.respond(handshake.encodeFrame(outgoing)).forEach {
                    pending.addAll(handshake.accept(handshake.decodeFrame(it)).frames)
                }
            }
            assertEquals(listOf(0), contentRequests)
            assertTrue(handshake.established)
            assertFalse(handshake.contentEncryptionEnabled)
            assertTrue(peer.videoRequested)
        } finally { handshake.close() }
    }

    @Test
    fun originalBooleanResultSequenceStillWorksWithoutDeviceInfoOrFeatureExchange() {
        val handshake = handshake()
        try {
            handshake.start()
            val version = handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
            assertEquals(listOf(CarLifeService.HU_STATISTICS), version.frames.map { it.serviceType })
            assertArrayEquals(hex("0a0831323334353637381205342e302e30181022083230333532313031280030003800"),
                version.frames.single().payload)
            val result = handshake.accept(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
            assertEquals(listOf(CarLifeService.HU_AUTHENTICATION_RESULT_ACK, CarLifeService.VIDEO_ENCODER_INIT),
                result.frames.map { it.serviceType })
            assertTrue(handshake.established)
            assertFalse(handshake.contentEncryptionEnabled)
            val frame = command(CarLifeService.TOUCH_HARD_KEY, byteArrayOf(8, 16))
            assertSame(frame, handshake.encodeFrame(frame))
            assertSame(frame, handshake.decodeFrame(frame))
        } finally { handshake.close() }
    }

    @Test
    fun receiverDisablingEncryptionOverridesPhoneSupportWithoutBreakingAuthentication() {
        val config = config().copy(featureConfig = CarLifeFeatureConfigList(
            listOf(CarLifeFeatureConfig("CONTENT_ENCRYPTION", 0))))
        val handshake = CarLifeHandshake(config, { CHALLENGE })
        val commands = mutableListOf<Int>()
        try {
            authenticate(handshake, commands, peer = CarLifeTestPhone(contentEncryption = 1))
            assertFalse(handshake.contentEncryptionEnabled)
            assertFalse(CarLifeService.HU_CONTENT_PUBLIC_KEY in commands)
        } finally { handshake.close() }
    }

    @Test
    fun invalidAndConflictingDeclarationsFailInsteadOfSilentlyChangingModes() {
        for (flags in listOf(listOf(2), listOf(0, 1))) {
            val handshake = handshake()
            try {
                handshake.start()
                handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
                val failure = assertThrows(CarLifeConnectionException::class.java) {
                    handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST,
                        CarLifeProtoCodec.encode(CarLifeFeatureConfigList(flags.map {
                            CarLifeFeatureConfig("CONTENT_ENCRYPTION", it) }))))
                }
                assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
                assertFalse(handshake.established)
            } finally { handshake.close() }
        }
        for (initialFlag in listOf(0, 1)) {
            val handshake = handshake()
            try {
                authenticate(handshake, peer = CarLifeTestPhone(contentEncryption = initialFlag))
                val failure = assertThrows(CarLifeConnectionException::class.java) {
                    handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST,
                        CarLifeProtoCodec.encode(CarLifeFeatureConfigList(listOf(
                            CarLifeFeatureConfig("CONTENT_ENCRYPTION", 1 - initialFlag))))))
                }
                assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
                assertEquals(initialFlag == 1, handshake.contentEncryptionEnabled)
            } finally { handshake.close() }
        }
    }

    @Test
    fun explicitKeyRequestRequiresNegotiationAndCannotOverrideAZeroDeclaration() {
        val handshake = handshake()
        try {
            val peer = CarLifeTestPhone()
            handshake.start()
            handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
            handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(peer.info)))
            handshake.accept(command(CarLifeService.MOBILE_AUTHENTICATION_RESPONSE,
                CarLifeProtoCodec.encodeAuthenticationText(peer.proof(CHALLENGE))))
            val ack = handshake.accept(command(CarLifeService.MOBILE_PHONE_ELIGIBILITY, byteArrayOf(8, 1)))
            assertEquals(listOf(CarLifeService.HU_AUTHENTICATION_RESULT_ACK), ack.frames.map { it.serviceType })
            val failure = assertThrows(CarLifeConnectionException::class.java) {
                handshake.accept(command(CarLifeService.MOBILE_START_CONTENT_ENCRYPTION))
            }
            assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
            assertFalse(handshake.established)
        } finally { handshake.close() }
        val plain = handshake()
        try {
            authenticate(plain, peer = CarLifeTestPhone(contentEncryption = 0))
            val failure = assertThrows(CarLifeConnectionException::class.java) {
                plain.accept(command(CarLifeService.MOBILE_START_CONTENT_ENCRYPTION))
            }
            assertEquals(CarLifeFailureKind.CONTENT_ENCRYPTION_FAILED, failure.failureKind)
            assertFalse(plain.contentEncryptionEnabled)
        } finally { plain.close() }
    }

    @Test
    fun heartbeatUsesVideoChannelAndEmptyPlaintextPayload() {
        val handshake = handshake()
        val frame = handshake.heartbeat(0x12345678)
        assertEquals(CarLifeChannel.VIDEO, frame.channel)
        assertEquals(CarLifeService.VIDEO_HEARTBEAT, frame.serviceType)
        assertEquals(0x12345678, frame.timestamp)
        assertEquals(0, frame.payload.size)
        handshake.close()
    }

    private fun authenticate(
        handshake: CarLifeHandshake,
        commands: MutableList<Int> = mutableListOf(),
        encryptionReadyPayload: ByteArray? = null,
        peer: CarLifeTestPhone = CarLifeTestPhone(),
    ): CarLifeHandshakeOutput {
        val pending = java.util.ArrayDeque<CarLifeFrame>()
        if (handshake.state == CarLifeHandshakeState.NEW) pending.addAll(handshake.start().frames)
        else pending.addAll(handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(peer.info))).frames)
        var established: CarLifeHandshakeOutput? = null
        while (pending.isNotEmpty()) {
            val outgoing = pending.removeFirst()
            commands += outgoing.serviceType
            peer.respond(handshake.encodeFrame(outgoing)).forEach { reply ->
                val incoming = if (reply.serviceType == CarLifeService.MOBILE_CONTENT_ENCRYPTION_READY &&
                    encryptionReadyPayload != null
                ) reply.copy(payload = encryptionReadyPayload) else reply
                val output = handshake.accept(handshake.decodeFrame(incoming))
                if (CarLifeHandshakeEvent.Established in output.events) established = output
                pending.addAll(output.frames)
            }
        }
        assertEquals(peer.encrypted, handshake.contentEncryptionEnabled)
        assertTrue(peer.videoRequested)
        return requireNotNull(established)
    }

    private fun handshake() = CarLifeHandshake(config(), { CHALLENGE })
    private fun config(gpsSupported: Boolean = true) = CarLifeHandshakeConfig(
        receiverIdentifier = "00000000-0000-0000-0000-000000000001",
        deviceInfo = CarLifeDeviceInfo(os = "Android", manufacturer = "NEUSOFT", model = "E01", sdk = "22"),
        videoEncoderInfo = CarLifeVideoEncoderInfo(1920, 720, 30),
        featureConfig = CarLifeFeatureConfigList(listOf(CarLifeFeatureConfig("CONNECT_TYPE", 2))),
        vehicleInfo = CarLifeVehicleInfoList(if (gpsSupported) listOf(CarLifeVehicleInfo(0, 1)) else emptyList()),
    )
    private fun command(type: Int, payload: ByteArray = ByteArray(0)) = CarLifeTestPhone.command(type, payload)
    private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private companion object { const val CHALLENGE = "000102030405060708090a0b0c0d0e0f" }
}
