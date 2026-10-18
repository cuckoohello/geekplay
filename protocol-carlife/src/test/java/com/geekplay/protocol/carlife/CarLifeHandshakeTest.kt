package com.geekplay.protocol.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeHandshakeTest {
    @Test
    fun handshakeProducesProtocolSequenceAndFirstVideoProof() {
        val handshake = CarLifeHandshake(config())

        val start = handshake.start()
        assertEquals(
            listOf(CarLifeService.HU_PROTOCOL_VERSION),
            start.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.Progress(0)),
            start.events,
        )

        val negotiated = handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )
        assertEquals(
            listOf(CarLifeService.HU_STATISTICS),
            negotiated.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.Progress(30)),
            negotiated.events,
        )

        val deviceInfo = handshake.accept(
            command(
                CarLifeService.MOBILE_DEVICE_INFO,
                CarLifeProtoCodec.encode(
                    CarLifeDeviceInfo(os = "Android", sdkInt = 33),
                ),
            ),
        )
        assertEquals(
            listOf(CarLifeService.HU_DEVICE_INFO),
            deviceInfo.frames.map(CarLifeFrame::serviceType),
        )
        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0801")),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(
                CarLifeHandshakeEvent.Progress(70),
                CarLifeHandshakeEvent.Established,
            ),
            authenticated.events,
        )
        val negotiatedVideo = CarLifeVideoEncoderInfo(1280, 720, 30)
        val ready = handshake.accept(
            command(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                CarLifeProtoCodec.encode(negotiatedVideo),
            ),
        )

        assertTrue(ready.frames.isEmpty())
        assertEquals(
            listOf(CarLifeHandshakeEvent.VideoInitialized(negotiatedVideo)),
            ready.events,
        )
        assertEquals(CarLifeHandshakeState.WAITING_FOR_VIDEO, handshake.state)

        val firstVideo = handshake.accept(
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = byteArrayOf(0, 0, 0, 1),
            ),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.FirstVideoPacket),
            firstVideo.events,
        )
        assertEquals(CarLifeHandshakeState.STREAMING, handshake.state)
        val redundantVideo = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
        )
        assertSame(CarLifeHandshakeOutput.EMPTY, handshake.accept(redundantVideo))
        assertSame(CarLifeHandshakeOutput.EMPTY, handshake.accept(redundantVideo))
    }

    @Test
    fun featureConfigRequestIsOptionalAndDoesNotBlockAuthentication() {
        val config = config()
        val handshake = CarLifeHandshake(config)
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        repeat(2) {
            val response = handshake.accept(
                command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST, hex("0800")),
            )

            assertEquals(
                listOf(CarLifeService.HU_FEATURE_CONFIG_RESPONSE),
                response.frames.map(CarLifeFrame::serviceType),
            )
            assertEquals(
                config.featureConfig,
                CarLifeProtoCodec.decodeFeatureConfigList(
                    response.frames.single().payload,
                ),
            )
            assertEquals(
                CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION,
                handshake.state,
            )
        }

        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0801")),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
    }

    @Test
    fun featureConfigProviderReadsTheCurrentFeatureState() {
        var current = CarLifeFeatureConfigList(
            features = listOf(
                CarLifeFeatureConfig("CONNECT_TYPE", 5),
                CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 0),
            ),
        )
        val handshake = CarLifeHandshake(
            config().copy(featureConfigProvider = { current }),
        )
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val wifiResponse = handshake.accept(
            command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST, ByteArray(0)),
        )
        current = current.copy(
            features = current.features.map { feature ->
                if (feature.key == "AUDIO_TRANSMISSION_MODE") {
                    feature.copy(value = 1)
                } else {
                    feature
                }
            },
        )
        val bluetoothResponse = handshake.accept(
            command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST, ByteArray(0)),
        )

        assertEquals(
            0,
            CarLifeProtoCodec.decodeFeatureConfigList(
                wifiResponse.frames.single().payload,
            ).features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value,
        )
        assertEquals(
            1,
            CarLifeProtoCodec.decodeFeatureConfigList(
                bluetoothResponse.frames.single().payload,
            ).features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value,
        )
    }

    @Test
    fun gpsCapabilityAndSubscriptionControlsDoNotChangeHandshakeState() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val response = handshake.accept(
            command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST, ByteArray(0)),
        )

        assertEquals(
            listOf(CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE),
            response.frames.map(CarLifeFrame::serviceType),
        )
        assertArrayEquals(
            hex("0801120408001001"),
            response.frames.single().payload,
        )
        assertEquals(
            CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION,
            handshake.state,
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.GpsReportingChanged(true)),
            handshake.accept(
                command(
                    CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START,
                    hex("080010011800"),
                ),
            ).events,
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.GpsReportingChanged(false)),
            handshake.accept(
                command(
                    CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP,
                    hex("080010011800"),
                ),
            ).events,
        )
        assertEquals(
            CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION,
            handshake.state,
        )
    }

    @Test
    fun disabledGpsReportsNoCapabilityAndIgnoresSubscriptionControls() {
        val handshake = CarLifeHandshake(config(gpsSupported = false))
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val response = handshake.accept(
            command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST, ByteArray(0)),
        )
        val start = handshake.accept(
            command(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START,
                hex("080010011800"),
            ),
        )

        assertArrayEquals(hex("0800"), response.frames.single().payload)
        assertTrue(start.frames.isEmpty())
        assertTrue(start.events.isEmpty())
    }

    @Test
    fun unsupportedOrMalformedCarDataControlsAreIgnored() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        assertTrue(
            handshake.accept(
                command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, hex("0801")),
            ).events.isEmpty(),
        )
        assertTrue(
            handshake.accept(
                command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, ByteArray(0)),
            ).events.isEmpty(),
        )
    }

    @Test
    fun lateDeviceInfoIsAcknowledgedWithoutBlockingVideoStart() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0801")),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
        assertTrue(authenticated.events.contains(CarLifeHandshakeEvent.Established))
        val negotiatedVideo = CarLifeVideoEncoderInfo(1920, 720, 0)
        val completed = handshake.accept(
            command(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                CarLifeProtoCodec.encode(negotiatedVideo),
            ),
        )

        assertTrue(completed.frames.isEmpty())
        assertEquals(
            listOf(CarLifeHandshakeEvent.VideoInitialized(negotiatedVideo)),
            completed.events,
        )

        val deviceInfo = handshake.accept(
            command(
                CarLifeService.MOBILE_DEVICE_INFO,
                CarLifeProtoCodec.encode(CarLifeDeviceInfo(os = "Android")),
            ),
        )
        assertEquals(
            listOf(CarLifeService.HU_DEVICE_INFO),
            deviceInfo.frames.map(CarLifeFrame::serviceType),
        )
        assertTrue(deviceInfo.events.isEmpty())
    }

    @Test
    fun videoInitializationCannotBypassAuthentication() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val prematureVideoInit = handshake.accept(
            command(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                CarLifeProtoCodec.encode(CarLifeVideoEncoderInfo(1920, 720, 30)),
            ),
        )
        assertTrue(prematureVideoInit.frames.isEmpty())
        assertEquals(
            CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION,
            handshake.state,
        )

        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0801")),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION,
            handshake.state,
        )
    }

    @Test
    fun rejectedVersionAndAuthenticationBecomeTypedEvents() {
        val versionHandshake = CarLifeHandshake(config())
        versionHandshake.start()
        assertEquals(
            listOf(CarLifeHandshakeEvent.VersionUnsupported),
            versionHandshake.accept(
                command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0802")),
            ).events,
        )

        val authenticationHandshake = CarLifeHandshake(config())
        authenticationHandshake.start()
        authenticationHandshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.AuthenticationFailed),
            authenticationHandshake.accept(
                command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0800")),
            ).events,
        )
    }

    @Test
    fun rejectedAuthenticationIsAcknowledgedBeforeFailure() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, hex("0801")),
        )

        val rejected = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, hex("0800")),
        )

        assertEquals(
            listOf(CarLifeService.HU_AUTHENTICATION_RESULT_ACK),
            rejected.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.AuthenticationFailed),
            rejected.events,
        )
        assertEquals(CarLifeHandshakeState.FAILED, handshake.state)
    }

    @Test
    fun heartbeatUsesVideoChannelAndEmptyPayload() {
        val frame = CarLifeHandshake(config()).heartbeat(0x12345678)

        assertEquals(CarLifeChannel.VIDEO, frame.channel)
        assertEquals(CarLifeService.VIDEO_HEARTBEAT, frame.serviceType)
        assertEquals(0x12345678, frame.timestamp)
        assertEquals(0, frame.payload.size)
    }

    private fun config(gpsSupported: Boolean = true): CarLifeHandshakeConfig =
        CarLifeHandshakeConfig(
            statistics = CarLifeStatisticsInfo(
                cuid = "GeekPlay",
                versionName = "0.2.68",
                versionCode = 78,
                channel = "GeekPlay",
                connectCount = 1,
                connectSuccessCount = 0,
                connectTimeMillis = 0,
            ),
            deviceInfo = CarLifeDeviceInfo(
                os = "Android",
                model = "E01",
                sdkInt = 22,
            ),
            videoEncoderInfo = CarLifeVideoEncoderInfo(
                width = 1920,
                height = 720,
                frameRate = 30,
            ),
            featureConfig = CarLifeFeatureConfigList(
                features = listOf(
                    CarLifeFeatureConfig("CONNECT_TYPE", 2),
                ),
            ),
            vehicleInfo = CarLifeVehicleInfoList(
                modules = if (gpsSupported) {
                    listOf(
                        CarLifeVehicleInfo(
                            moduleId = CarLifeVehicleModule.GPS,
                            supportFlag = 1,
                        ),
                    )
                } else {
                    emptyList()
                },
            ),
        )

    private fun command(serviceType: Int, payload: ByteArray): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = serviceType,
            payload = payload,
        )

    companion object {
        private fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
