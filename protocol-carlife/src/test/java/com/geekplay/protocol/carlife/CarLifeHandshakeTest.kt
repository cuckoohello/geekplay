package com.geekplay.protocol.carlife

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeHandshakeTest {
    @Test
    fun legacyHandshakeEstablishesAndReportsFirstVideo() {
        val handshake = CarLifeHandshake(config())
        assertEquals(
            listOf(CarLifeService.HU_PROTOCOL_VERSION),
            handshake.start().frames.map(CarLifeFrame::serviceType),
        )

        val matched = handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)),
        )
        assertEquals(listOf(CarLifeService.HU_STATISTICS), matched.frames.map(CarLifeFrame::serviceType))
        assertEquals(listOf(CarLifeHandshakeEvent.Progress(30)), matched.events)
        assertEquals(CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION, handshake.state)

        val device = handshake.accept(
            command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(CarLifeTestPhone().info)),
        )
        assertEquals(listOf(CarLifeService.HU_DEVICE_INFO), device.frames.map(CarLifeFrame::serviceType))
        assertTrue(handshake.phoneSummary().orEmpty().contains("OPPO"))

        val feature = handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST))
        assertEquals(
            listOf(CarLifeService.HU_FEATURE_CONFIG_RESPONSE),
            feature.frames.map(CarLifeFrame::serviceType),
        )

        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, byteArrayOf(8, 1)),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.Progress(70), CarLifeHandshakeEvent.Established),
            authenticated.events,
        )
        assertEquals(CarLifeHandshakeState.WAITING_FOR_VIDEO_INITIALIZATION, handshake.state)

        val video = CarLifeVideoEncoderInfo(1280, 720, 30)
        val initialized = handshake.accept(
            command(CarLifeService.VIDEO_ENCODER_INIT_DONE, CarLifeProtoCodec.encode(video)),
        )
        assertEquals(listOf(CarLifeHandshakeEvent.VideoInitialized(video)), initialized.events)
        val frame = CarLifeFrame(
            CarLifeChannel.VIDEO,
            CarLifeService.VIDEO_DATA,
            byteArrayOf(0, 0, 0, 1, 0x65),
        )
        assertEquals(listOf(CarLifeHandshakeEvent.FirstVideoPacket), handshake.accept(frame).events)
        assertEquals(CarLifeHandshakeState.STREAMING, handshake.state)
        handshake.close()
    }

    @Test
    fun foregroundAndScreenOnNotificationsAreIgnoredWithoutStateChange() {
        val handshake = handshakeAtAuthentication()
        val before = handshake.state

        for (service in listOf(
            CarLifeService.MOBILE_SCREEN_ON,
            CarLifeService.MOBILE_FOREGROUND,
        )) {
            val output = handshake.accept(command(service))
            assertTrue(output.frames.isEmpty())
            assertTrue(output.events.isEmpty())
            assertEquals(before, handshake.state)
        }

        assertEquals("MOBILE_SCREEN_ON", CarLifeService.nameOf(CarLifeService.MOBILE_SCREEN_ON))
        assertEquals("MOBILE_FOREGROUND", CarLifeService.nameOf(CarLifeService.MOBILE_FOREGROUND))
        handshake.close()
    }

    @Test
    fun authenticationRejectedFailsHandshake() {
        val handshake = handshakeAtAuthentication()
        val rejected = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, byteArrayOf(8, 0)),
        )
        assertEquals(listOf(CarLifeService.HU_AUTHENTICATION_RESULT_ACK), rejected.frames.map(CarLifeFrame::serviceType))
        assertTrue(rejected.events.single() is CarLifeHandshakeEvent.AuthenticationFailed)
        assertEquals(CarLifeHandshakeState.FAILED, handshake.state)
        handshake.close()
    }

    @Test
    fun earlyDeviceInformationIsRetainedAndDeviceInfoIsSentAfterVersionMatch() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        val phoneInfo = CarLifeTestPhone().info

        val early = handshake.accept(
            command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(phoneInfo)),
        )
        assertTrue(early.frames.isEmpty())
        assertTrue(handshake.phoneSummary().orEmpty().contains("OPPO"))

        val matched = handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_STATISTICS,
                CarLifeService.HU_DEVICE_INFO,
            ),
            matched.frames.map(CarLifeFrame::serviceType),
        )

        val duplicate = handshake.accept(
            command(CarLifeService.MOBILE_DEVICE_INFO, CarLifeProtoCodec.encode(phoneInfo)),
        )
        assertTrue(duplicate.frames.isEmpty())

        val authenticated = handshake.accept(
            command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, byteArrayOf(8, 1)),
        )
        assertEquals(
            listOf(
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
            ),
            authenticated.frames.map(CarLifeFrame::serviceType),
        )
        handshake.close()
    }

    @Test
    fun featureConfigRequestUsesCurrentFeatureValues() {
        var current = CarLifeFeatureConfigList(
            listOf(CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 0)),
        )
        val handshake = CarLifeHandshake(
            config().copy(featureConfigProvider = { current }),
        )
        handshake.start()
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        val initial = handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST))
        assertEquals(
            0,
            CarLifeProtoCodec.decodeFeatureConfigList(initial.frames.single().payload)
                .features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value,
        )
        current = current.copy(
            features = listOf(CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 1)),
        )
        val updated = handshake.accept(command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST))
        assertEquals(
            1,
            CarLifeProtoCodec.decodeFeatureConfigList(updated.frames.single().payload)
                .features.single { it.key == "AUDIO_TRANSMISSION_MODE" }.value,
        )
        handshake.close()
    }

    @Test
    fun gpsCapabilityAndSubscriptionControlsDoNotChangeHandshakeState() {
        val handshake = handshakeAtAuthentication()
        val response = handshake.accept(command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST))
        assertEquals(
            listOf(CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE),
            response.frames.map(CarLifeFrame::serviceType),
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.GpsReportingChanged(true)),
            handshake.accept(
                command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START, hex("080010011800")),
            ).events,
        )
        assertEquals(
            listOf(CarLifeHandshakeEvent.GpsReportingChanged(false)),
            handshake.accept(
                command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP, hex("080010011800")),
            ).events,
        )
        assertEquals(CarLifeHandshakeState.WAITING_FOR_AUTHENTICATION, handshake.state)
        handshake.close()
    }

    @Test
    fun unsupportedVersionFailsHandshake() {
        val handshake = CarLifeHandshake(config())
        handshake.start()
        val unsupported = handshake.accept(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 0)),
        )
        assertEquals(listOf(CarLifeHandshakeEvent.VersionUnsupported), unsupported.events)
        assertEquals(CarLifeHandshakeState.FAILED, handshake.state)
        handshake.close()
    }

    @Test
    fun expectationNamesTheNextExpectedFrame() {
        val handshake = CarLifeHandshake(config())
        assertEquals(
            listOf(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS),
            handshake.start().let { handshake.expectation().expectedServices },
        )
        handshake.accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        assertEquals(
            listOf(CarLifeService.MOBILE_AUTHENTICATION_RESULT),
            handshake.expectation().expectedServices,
        )
        handshake.close()
    }

    @Test
    fun malformedDeviceInfoIsReportedAsAuthenticationFailure() {
        val handshake = handshakeAtAuthentication()
        val error = assertThrows(CarLifeConnectionException::class.java) {
            handshake.accept(command(CarLifeService.MOBILE_DEVICE_INFO, byteArrayOf(0x0f)))
        }
        assertEquals(CarLifeFailureKind.AUTHENTICATION_FAILED, error.failureKind)
        handshake.close()
    }

    @Test
    fun malformedAuthenticationResultIsReportedAsAuthenticationFailure() {
        val handshake = handshakeAtAuthentication()
        val error = assertThrows(CarLifeConnectionException::class.java) {
            handshake.accept(command(CarLifeService.MOBILE_AUTHENTICATION_RESULT))
        }
        assertEquals(CarLifeFailureKind.AUTHENTICATION_FAILED, error.failureKind)
        handshake.close()
    }

    @Test
    fun malformedVideoInitializationIsReportedAsMediaStartFailure() {
        val handshake = handshakeAtAuthentication()
        handshake.accept(command(CarLifeService.MOBILE_AUTHENTICATION_RESULT, byteArrayOf(8, 1)))
        val error = assertThrows(CarLifeConnectionException::class.java) {
            handshake.accept(command(CarLifeService.VIDEO_ENCODER_INIT_DONE))
        }
        assertEquals(CarLifeFailureKind.MEDIA_START_FAILED, error.failureKind)
        handshake.close()
    }

    private fun handshakeAtAuthentication(): CarLifeHandshake =
        CarLifeHandshake(config()).apply {
            start()
            accept(command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)))
        }

    private fun config(gpsSupported: Boolean = true) = CarLifeHandshakeConfig(
        deviceInfo = CarLifeDeviceInfo(os = "Android", manufacturer = "NEUSOFT", model = "E01", sdk = "22"),
        videoEncoderInfo = CarLifeVideoEncoderInfo(1920, 720, 30),
        featureConfig = CarLifeFeatureConfigList(listOf(CarLifeFeatureConfig("CONNECT_TYPE", 2))),
        vehicleInfo = CarLifeVehicleInfoList(
            if (gpsSupported) listOf(CarLifeVehicleInfo(0, 1)) else emptyList(),
        ),
    )

    private fun command(type: Int, payload: ByteArray = ByteArray(0)) =
        CarLifeTestPhone.command(type, payload)

    private fun hex(value: String) =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
