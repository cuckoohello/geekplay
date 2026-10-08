package com.shilapi.xcertplay.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLifeProtoCodecTest {
    @Test
    fun protocolAndVideoMessagesMatchKnownProtobufBytes() {
        assertArrayEquals(
            hex("08041000"),
            CarLifeProtoCodec.encode(CarLifeProtocolVersion(4, 0)),
        )
        assertArrayEquals(
            hex("08800f10d005181e"),
            CarLifeProtoCodec.encode(
                CarLifeVideoEncoderInfo(
                    width = 1920,
                    height = 720,
                    frameRate = 30,
                ),
            ),
        )
    }

    @Test
    fun typedDecodersReadPhoneHandshakeMessages() {
        assertEquals(
            1,
            CarLifeProtoCodec.decodeProtocolVersionMatchStatus(hex("0801")).matchStatus,
        )
        assertTrue(
            CarLifeProtoCodec.decodeAuthenticationResult(hex("0801")).authenticated,
        )
        assertFalse(
            CarLifeProtoCodec.decodeAuthenticationResult(hex("0800")).authenticated,
        )
        assertEquals(
            CarLifeVideoEncoderInfo(1280, 720, 0),
            CarLifeProtoCodec.decodeVideoEncoderInfo(hex("08800a10d0051800")),
        )
    }

    @Test
    fun deviceInfoDecoderIgnoresUnknownFieldsButKeepsKnownOnes() {
        val info = CarLifeProtoCodec.decodeDeviceInfo(
            hex("0a07416e64726f696480061da80107"),
        )

        assertEquals("Android", info.os)
        assertEquals(7, info.sdkInt)
    }

    @Test
    fun touchAndHardKeyMessagesMatchOfficialProtoSchemas() {
        assertArrayEquals(
            hex("080210800a18d005"),
            CarLifeProtoCodec.encode(
                CarLifeTouchAction(
                    action = CarLifeTouchActionCode.MOVE,
                    x = 1280,
                    y = 720,
                ),
            ),
        )
        assertArrayEquals(
            hex("0810"),
            CarLifeProtoCodec.encode(CarLifeHardKey(CarLifeHardKeyCode.NEXT_TRACK)),
        )
    }

    @Test
    fun subscriptionListMatchesKnownModuleZeroBytes() {
        val request = CarLifeSubscriptionList(
            modules = listOf(CarLifeSubscriptionModule(moduleId = 0)),
        )

        assertArrayEquals(
            hex("080112020800"),
            CarLifeProtoCodec.encode(request),
        )
        assertEquals(
            CarLifeSubscriptionList(
                modules = listOf(
                    CarLifeSubscriptionModule(moduleId = 0, supported = true),
                ),
            ),
            CarLifeProtoCodec.decodeSubscriptionList(hex("0801120408001001")),
        )
    }

    @Test
    fun navigationDecoderIgnoresOldAndHonorFieldSixWireTypes() {
        val expected = CarLifeNavigationInfo(
            action = 1,
            nextTurn = 3,
            roadName = "East Road",
            totalDistanceMeters = 1_200,
            remainDistanceMeters = 85,
        )
        val fieldsOneToFive = "080110031a094561737420526f616420b0092855"

        assertEquals(
            expected,
            CarLifeProtoCodec.decodeNavigationInfo(
                hex(fieldsOneToFive + "30ac02"),
            ),
        )
        assertEquals(
            expected,
            CarLifeProtoCodec.decodeNavigationInfo(
                hex(fieldsOneToFive + "3203010203"),
            ),
        )
    }

    @Test
    fun decodesOfficialPcmInitializationFields() {
        assertEquals(
            CarLifeAudioConfig(
                sampleRate = 48_000,
                channelConfig = 2,
                sampleFormat = 16,
            ),
            CarLifeProtoCodec.decodeAudioConfig(hex("0880f70210021810")),
        )
    }

    @Test
    fun malformedOrMissingRequiredFieldsAreRejected() {
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeAuthenticationResult(byteArrayOf())
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeProtocolVersionMatchStatus(hex("0880"))
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeSubscriptionList(hex("0802120408001001"))
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeNavigationInfo(hex("080110031a00"))
        }
    }

    companion object {
        private fun hex(value: String): ByteArray =
            value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
