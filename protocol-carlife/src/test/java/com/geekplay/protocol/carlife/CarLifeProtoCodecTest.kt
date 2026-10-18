package com.geekplay.protocol.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun officialVehicleIdentityMessagesMatchCarlifeFourPointZeroBytes() {
        assertArrayEquals(
            hex(
                "0a0831323334353637381205342e302e301810" +
                    "22083230333532313031280030003800",
            ),
            CarLifeProtoCodec.encode(
                CarLifeStatisticsInfo(
                    cuid = "12345678",
                    versionName = "4.0.0",
                    versionCode = 16,
                    channel = "20352101",
                    connectCount = 0,
                    connectSuccessCount = 0,
                    connectTimeMillis = 0,
                ),
            ),
        )
        assertArrayEquals(
            hex("0a07416e64726f6964c20105342e302e30"),
            CarLifeProtoCodec.encode(
                CarLifeDeviceInfo(
                    os = "Android",
                    carlifeVersion = "4.0.0",
                ),
            ),
        )
    }

    @Test
    fun featureConfigAndEmptyVehicleInfoMatchOfficialSchemas() {
        val featureConfig = CarLifeFeatureConfigList(
            features = listOf(
                CarLifeFeatureConfig(
                    key = "CONNECT_TYPE",
                    value = 5,
                ),
            ),
        )

        assertArrayEquals(
            hex("080112100a0c434f4e4e4543545f545950451005"),
            CarLifeProtoCodec.encode(featureConfig),
        )
        assertEquals(
            featureConfig,
            CarLifeProtoCodec.decodeFeatureConfigList(
                hex("080112100a0c434f4e4e4543545f545950451005"),
            ),
        )
        assertArrayEquals(
            hex("0800"),
            CarLifeProtoCodec.encode(CarLifeVehicleInfoList(emptyList())),
        )
        val gpsCapability = CarLifeVehicleInfoList(
            modules = listOf(
                CarLifeVehicleInfo(
                    moduleId = CarLifeVehicleModule.GPS,
                    supportFlag = 1,
                ),
            ),
        )
        assertArrayEquals(
            hex("0801120408001001"),
            CarLifeProtoCodec.encode(gpsCapability),
        )
        assertEquals(
            gpsCapability,
            CarLifeProtoCodec.decodeVehicleInfoList(
                hex("0801120408001001"),
            ),
        )
        assertEquals(
            CarLifeVehicleInfo(
                moduleId = CarLifeVehicleModule.GPS,
                supportFlag = 1,
                frequency = 0,
            ),
            CarLifeProtoCodec.decodeVehicleInfo(hex("080010011800")),
        )
    }

    @Test
    fun featureConfigSupportsCarlifeFourPointZeroBluetoothAudioMetadata() {
        val featureConfig = CarLifeFeatureConfigList(
            features = listOf(
                CarLifeFeatureConfig("CONNECT_TYPE", 5),
                CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 1),
            ),
            huBtAudioSupport = true,
            huBtName = "GEELY",
            huBtMac = "AA:BB:CC:DD:EE:FF",
        )

        assertArrayEquals(
            hex(
                "080212100a0c434f4e4e4543545f545950451005" +
                    "121b0a17415544494f5f5452414e534d495353494f4e5f4d4f44451001" +
                    "180122054745454c592a1141413a42423a43433a44443a45453a4646",
            ),
            CarLifeProtoCodec.encode(featureConfig),
        )
        assertEquals(
            featureConfig,
            CarLifeProtoCodec.decodeFeatureConfigList(
                CarLifeProtoCodec.encode(featureConfig),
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
    fun deviceInfoDecoderReadsCarlifeFourPointZeroVersionField() {
        val info = CarLifeProtoCodec.decodeDeviceInfo(
            hex("0a07416e64726f6964c20105342e302e30"),
        )

        assertEquals("Android", info.os)
        assertNull(info.bluetoothAddress)
        assertEquals("4.0.0", info.carlifeVersion)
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
    fun carGpsMatchesOfficialProto2GeneratedBytesIncludingSignedFields() {
        val gps = CarLifeCarGps(
            antennaState = 0,
            signalQuality = 0,
            latitude = -12_345_678,
            longitude = 120_155_070,
            height = -12,
            speed = 456,
            heading = 2_712,
            year = 2026,
            month = 10,
            day = 8,
            hours = 6,
            minutes = 7,
            seconds = 8,
            fix = 0,
            hdop = 0,
            pdop = 85,
            vdop = 0,
            satellitesUsed = 8,
            satellitesVisible = 12,
            horizontalPositionError = 0,
            verticalPositionError = 0,
            northSpeed = -123,
            eastSpeed = 456,
            verticalSpeed = 0,
            timestampMillis = 1_791_443_228_000L,
        )

        assertArrayEquals(
            hex(
                "0800100018b2bd8efaffffffffff0120bed7a539" +
                    "28f4ffffffffffffffff0130c80338981540ea0f480a5008580660076808" +
                    "7000780080015588010090010898010ca00100a80100b00185ffffffff" +
                    "ffffffff01b801c803c00100c801e0aad9d29134",
            ),
            CarLifeProtoCodec.encode(gps),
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
    fun decodesStandardNavigationAndModuleStatusMessages() {
        val expected = CarLifeNavigationInfo(
            action = 1,
            nextTurn = 3,
            roadName = "East Road",
            totalDistanceMeters = 1_200,
            remainDistanceMeters = 85,
            remainingTimeSeconds = 300,
        )
        val fieldsOneToFive = "080110031a094561737420526f616420b0092855"

        assertEquals(
            expected,
            CarLifeProtoCodec.decodeNavigationInfo(
                hex(fieldsOneToFive + "30ac02"),
            ),
        )
        assertEquals(
            CarLifeModuleStatusList(
                statuses = listOf(
                    CarLifeModuleStatus(moduleId = 2, statusId = 1),
                    CarLifeModuleStatus(moduleId = 3, statusId = 0),
                ),
            ),
            CarLifeProtoCodec.decodeModuleStatusList(
                hex("0802120408021001120408031000"),
            ),
        )
    }

    @Test
    fun acceptsStandardNavigationTurnIconDataWithoutEta() {
        val fieldsOneToFive = "080110031a094561737420526f616420b0092855"

        assertEquals(
            CarLifeNavigationInfo(
                action = 1,
                nextTurn = 3,
                roadName = "East Road",
                totalDistanceMeters = 1_200,
                remainDistanceMeters = 85,
                remainingTimeSeconds = 0,
            ),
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
            CarLifeProtoCodec.decodeFeatureConfigList(
                hex("080212100a0c434f4e4e4543545f545950451005"),
            )
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeVehicleInfoList(hex("08011202080012020801"))
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeVehicleInfo(ByteArray(0))
        }
        assertThrows(CarLifeProtocolException::class.java) {
            CarLifeProtoCodec.decodeModuleStatusList(hex("0802120408021001"))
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
