package com.geekplay.protocol.carlife

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Literal wire snapshots. These tests intentionally spell out every byte so a refactor cannot
 * silently change the CarLife framing, protobuf field numbers, or outer/inner header layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeWireGoldenTest {
    @Test
    fun protocolVersionStartMatchesLiteralOuterFrame() {
        val frame = CarLifeHandshake(config()).start().frames.single()

        assertArrayEquals(
            hex(
                "00000001" +
                    "0000000c" +
                    "0004" +
                    "0000" +
                    "00018001" +
                    "08041000",
            ),
            CarLifeFrameCodec.encode(frame),
        )
    }

    @Test
    fun twoFingerTouchMatchesLiteralOuterFrame() {
        val frame = CarLifeFrame(
            channel = CarLifeChannel.TOUCH,
            serviceType = CarLifeService.TOUCH_ACTION,
            payload = hex("088502106418c80120ac02289003"),
        )

        assertArrayEquals(
            hex(
                "00000006" +
                    "00000016" +
                    "000e" +
                    "0000" +
                    "00068001" +
                    "088502106418c80120ac02289003",
            ),
            CarLifeFrameCodec.encode(frame),
        )
    }

    @Test
    fun videoFrameMatchesLiteralLongHeader() {
        val frame = CarLifeFrame(
            channel = CarLifeChannel.VIDEO,
            serviceType = CarLifeService.VIDEO_DATA,
            payload = hex("0000000165"),
            timestamp = 0x01020304,
        )

        assertArrayEquals(
            hex(
                "00000002" +
                    "00000011" +
                    "00000005" +
                    "01020304" +
                    "00020001" +
                    "0000000165",
            ),
            CarLifeFrameCodec.encode(frame),
        )
    }

    @Test
    fun mediaFrameMatchesLiteralLongHeader() {
        val frame = CarLifeFrame(
            channel = CarLifeChannel.MEDIA,
            serviceType = CarLifeService.MEDIA_DATA,
            payload = hex("0102"),
            timestamp = 7,
        )

        assertArrayEquals(
            hex(
                "00000003" +
                    "0000000e" +
                    "00000002" +
                    "00000007" +
                    "00030006" +
                    "0102",
            ),
            CarLifeFrameCodec.encode(frame),
        )
    }

    private fun config() = CarLifeHandshakeConfig(
        deviceInfo = CarLifeDeviceInfo(
            os = "Android",
            manufacturer = "NEUSOFT",
            model = "E01",
            sdk = "22",
        ),
        videoEncoderInfo = CarLifeVideoEncoderInfo(1920, 720, 30),
        featureConfig = CarLifeFeatureConfigList(
            listOf(CarLifeFeatureConfig("CONNECT_TYPE", 2)),
        ),
        vehicleInfo = CarLifeVehicleInfoList(emptyList()),
    )

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
