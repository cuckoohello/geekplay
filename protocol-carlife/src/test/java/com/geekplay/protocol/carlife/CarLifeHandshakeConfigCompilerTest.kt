package com.geekplay.protocol.carlife

import android.hardware.usb.UsbDevice
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.vehicle.DisplaySize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarLifeHandshakeConfigCompilerTest {
    @Test
    fun genericWiredPlanUsesPinnedSdkIdentityAndNoVehicleSpecificCapabilities() {
        val config = CarLifeHandshakeConfigCompiler.compile(
            CarLifeLaunchRequest(
                usbDevice = usbDevice(),
                connectionMethod = CarLifeConnectionMethods.USB,
                displaySize = DisplaySize(1920, 720),
            ),
        )

        assertNull(config.deviceInfo.bluetoothAddress)
        assertEquals("4.0.0", config.deviceInfo.carlifeVersion)
        assertEquals(CarLifeVideoEncoderInfo(1920, 720, 30), config.videoEncoderInfo)
        assertEquals(
            listOf(
                CarLifeFeatureConfig("CONNECT_TYPE", 2),
                CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 0),
            ),
            config.featureConfig.features,
        )
        assertFalse(config.featureConfig.huBtAudioSupport ?: true)
        assertEquals(emptyList<CarLifeVehicleInfo>(), config.vehicleInfo.modules)
    }

    @Test
    fun bluetoothAudioModeSetsTransmissionModeAndCompatibilityFlag() {
        val config = CarLifeHandshakeConfigCompiler.compile(
            CarLifeLaunchRequest(
                usbDevice = usbDevice(),
                connectionMethod = CarLifeConnectionMethods.USB,
                displaySize = DisplaySize(1920, 720),
                carBluetoothAudioEnabled = true,
            ),
        )

        assertEquals(
            CarLifeFeatureConfig("AUDIO_TRANSMISSION_MODE", 1),
            config.featureConfig.features.single {
                it.key == "AUDIO_TRANSMISSION_MODE"
            },
        )
        assertTrue(config.featureConfig.huBtAudioSupport == true)
    }

    @Test
    fun oversizedDisplayIsScaledProportionallyAndAlignedForTheEncoder() {
        val config = CarLifeHandshakeConfigCompiler.compile(
            CarLifeLaunchRequest(
                usbDevice = usbDevice(),
                connectionMethod = CarLifeConnectionMethods.USB,
                displaySize = DisplaySize(3840, 1440),
            ),
        )

        assertEquals(CarLifeVideoEncoderInfo(1920, 720, 30), config.videoEncoderInfo)
    }

    @Test
    fun userScalePreservesAspectRatioAndAlignsToEvenPixels() {
        for ((scaleStep, expected) in listOf(
            7 to CarLifeVideoEncoderInfo(1280, 480, 30),
            5 to CarLifeVideoEncoderInfo(960, 360, 30),
            3 to CarLifeVideoEncoderInfo(640, 240, 30),
        )) {
            val config = CarLifeHandshakeConfigCompiler.compile(
                CarLifeLaunchRequest(
                    usbDevice = usbDevice(),
                    connectionMethod = CarLifeConnectionMethods.USB,
                    displaySize = DisplaySize(1920, 720),
                    videoScaleStep = scaleStep,
                ),
            )

            assertEquals(expected, config.videoEncoderInfo)
        }
    }

    @Test
    fun userScaleAppliesAfterTheEncoderCap() {
        val config = CarLifeHandshakeConfigCompiler.compile(
            CarLifeLaunchRequest(
                usbDevice = usbDevice(),
                connectionMethod = CarLifeConnectionMethods.USB,
                displaySize = DisplaySize(3840, 1440),
                videoScaleStep = 7,
            ),
        )

        assertEquals(CarLifeVideoEncoderInfo(1280, 480, 30), config.videoEncoderInfo)
    }

    @Test
    fun sharedTargetFrameRateReachesThePhoneEncoderRequest() {
        for (fps in listOf(15, 25, 45, 60)) {
            val config = CarLifeHandshakeConfigCompiler.compile(
                CarLifeLaunchRequest(
                    usbDevice = usbDevice(),
                    connectionMethod = CarLifeConnectionMethods.USB,
                    displaySize = DisplaySize(1280, 720),
                    targetVideoFrameRate = fps,
                ),
            )

            assertEquals(CarLifeVideoEncoderInfo(1280, 720, fps), config.videoEncoderInfo)
        }
    }

    @Test
    fun wirelessPlansAdvertiseTheirActualCarLifeConnectType() {
        val hotspot = CarLifeHandshakeConfigCompiler.compile(
            wirelessRequest(CarLifeTransportMode.WIFI_HOTSPOT),
        )
        val direct = CarLifeHandshakeConfigCompiler.compile(
            wirelessRequest(CarLifeTransportMode.WIFI_DIRECT),
        )

        assertEquals(
            CarLifeFeatureConfig("CONNECT_TYPE", 5),
            hotspot.featureConfig.features.first(),
        )
        assertEquals(
            CarLifeFeatureConfig("CONNECT_TYPE", 9),
            direct.featureConfig.features.first(),
        )
    }

    @Test
    fun wirelessRequestCannotBeCreatedWithoutACancellableEndpointProvider() {
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeLaunchRequest(
                connectionMethod = CarLifeConnectionMethods.WIFI_DIRECT,
                displaySize = DisplaySize(1280, 720),
            )
        }
    }

    @Test
    fun requestRejectsAnUnknownCarLifeMethod() {
        assertThrows(IllegalArgumentException::class.java) {
            CarLifeLaunchRequest(
                connectionMethod = ConnectionMethodKey(
                    CARLIFE_PROTOCOL_ID,
                    ConnectionMethodId("unknown"),
                ),
                displaySize = DisplaySize(1280, 720),
            )
        }
    }

    private fun wirelessRequest(mode: CarLifeTransportMode): CarLifeLaunchRequest =
        CarLifeLaunchRequest(
            connectionMethod = mode.connectionMethod(),
            displaySize = DisplaySize(1280, 720),
            wirelessEndpointProvider = object : CarLifeWirelessEndpointProvider {
                override fun awaitPhoneAddress(
                    onStatus: (CarLifeStatus) -> Unit,
                ): String = "192.168.49.2"

                override fun close() = Unit
            },
        )

    private fun CarLifeTransportMode.connectionMethod() =
        when (this) {
            CarLifeTransportMode.USB -> CarLifeConnectionMethods.USB
            CarLifeTransportMode.WIFI_HOTSPOT -> CarLifeConnectionMethods.HOTSPOT
            CarLifeTransportMode.WIFI_DIRECT -> CarLifeConnectionMethods.WIFI_DIRECT
        }

    private fun usbDevice(): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-accessory")
            ReflectionHelpers.setField(device, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(device, "mProductId", 0x2d00)
        }
}
