package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.view.View
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NativeCarLifeSessionTest {
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        AirPlayPersistence.saveLocationReportingEnabled(activity, false)
        AirPlayPersistence.saveCarPlayThemeMode(
            activity,
            com.shilapi.xcertplay.CarPlayThemeMode.LIGHT,
        )
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun factoryUsesPinnedCarlifeSdkIdentity() {
        val config = NativeCarLifeSessionFactory.handshakeConfig(
            activity,
            CarLifeTransport.USB_AOA,
        )
        val statistics = config.statistics

        assertEquals("20352101", statistics.channel)
        assertEquals("12345678", statistics.cuid)
        assertEquals("4.0.0", statistics.versionName)
        assertEquals(16, statistics.versionCode)
        assertEquals(0, statistics.connectCount)
        assertEquals(0, statistics.connectSuccessCount)
        assertNull(config.deviceInfo.bluetoothAddress)
        assertEquals("4.0.0", config.deviceInfo.carlifeVersion)
        assertTrue(config.vehicleInfo.modules.isEmpty())
        AirPlayPersistence.saveLocationReportingEnabled(activity, true)
        assertEquals(
            listOf(
                CarLifeVehicleInfo(
                    moduleId = CarLifeVehicleModule.GPS,
                    supportFlag = 1,
                ),
            ),
            NativeCarLifeSessionFactory
                .handshakeConfig(activity, CarLifeTransport.USB_AOA)
                .vehicleInfo
                .modules,
        )
        mapOf(
            CarLifeTransport.USB_AOA to 2,
            CarLifeTransport.WIFI_HOTSPOT to 5,
            CarLifeTransport.WIFI_DIRECT to 9,
        ).forEach { (transport, expectedConnectType) ->
            assertEquals(
                listOf(CarLifeFeatureConfig("CONNECT_TYPE", expectedConnectType)),
                NativeCarLifeSessionFactory
                    .handshakeConfig(activity, transport)
                    .featureConfig
                    .features,
            )
        }
    }

    @Test
    fun factoryReducesOnlyHotspotVideoRequest() {
        activity.resources.displayMetrics.widthPixels = 1920
        activity.resources.displayMetrics.heightPixels = 720

        assertEquals(
            CarLifeVideoEncoderInfo(1920, 720, 30),
            NativeCarLifeSessionFactory
                .handshakeConfig(activity, CarLifeTransport.USB_AOA)
                .videoEncoderInfo,
        )
        assertEquals(
            CarLifeVideoEncoderInfo(1280, 480, 30),
            NativeCarLifeSessionFactory
                .handshakeConfig(activity, CarLifeTransport.WIFI_HOTSPOT)
                .videoEncoderInfo,
        )
        assertEquals(
            CarLifeVideoEncoderInfo(1920, 720, 30),
            NativeCarLifeSessionFactory
                .handshakeConfig(activity, CarLifeTransport.WIFI_DIRECT)
                .videoEncoderInfo,
        )
    }

    @Test
    fun heartbeatContinuesWhileUsbReadIsBlocked() {
        val stream = BlockingAfterVersionMatchStream(
            CarLifeFrameCodec.encode(
                command(
                    CarLifeService.PROTOCOL_VERSION_MATCH_STATUS,
                    byteArrayOf(8, 1),
                ),
            ),
        )
        val session = NativeCarLifeSession(
            activity = activity,
            usbDevice = usbDevice(),
            listener = RecordingListener(),
            streamFactory = CarLifeUsbStreamFactory { _: UsbManager, _: UsbDevice? ->
                stream
            },
            handshake = CarLifeHandshake(config()),
            projectionFactory = TestCarLifeProjectionFactory,
            gpsPublisherFactory = TestCarLifeGpsPublisherFactory(),
        )

        session.start()

        assertTrue(stream.heartbeatSent.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf(
                CarLifeService.HU_PROTOCOL_VERSION,
                CarLifeService.HU_STATISTICS,
                CarLifeService.VIDEO_HEARTBEAT,
            ),
            synchronized(stream.sent) {
                stream.sent.take(3).map { CarLifeFrameCodec.decode(it).serviceType }
            },
        )

        session.close()
        assertTrue(stream.closed)
    }

    @Test
    fun sessionWritesHandshakeSequenceAndReportsFirstVideo() {
        val incoming = listOf(
            command(CarLifeService.PROTOCOL_VERSION_MATCH_STATUS, byteArrayOf(8, 1)),
            command(CarLifeService.MOBILE_FEATURE_CONFIG_REQUEST, byteArrayOf(8, 0)),
            command(
                CarLifeService.MOBILE_DEVICE_INFO,
                CarLifeProtoCodec.encode(CarLifeDeviceInfo(os = "Android", sdkInt = 33)),
            ),
            command(CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_REQUEST, ByteArray(0)),
            command(
                CarLifeService.MOBILE_AUTHENTICATION_RESULT,
                byteArrayOf(8, 1),
            ),
            command(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_START,
                byteArrayOf(8, 0, 16, 1, 24, 0),
            ),
            command(
                CarLifeService.MOBILE_CAR_DATA_SUBSCRIBE_STOP,
                byteArrayOf(8, 0, 16, 1, 24, 0),
            ),
            command(
                CarLifeService.VIDEO_ENCODER_INIT_DONE,
                CarLifeProtoCodec.encode(CarLifeVideoEncoderInfo(1280, 720, 30)),
            ),
            command(
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_DONE,
                byteArrayOf(8, 1, 18, 4, 8, 0, 16, 1),
            ),
            CarLifeFrame(
                channel = CarLifeChannel.VIDEO,
                serviceType = CarLifeService.VIDEO_DATA,
                payload = byteArrayOf(0, 0, 0, 1, 0x67),
            ),
        ).map(CarLifeFrameCodec::encode)
        val allIncoming = incoming.reduce(ByteArray::plus)
        val stream = FakeStream(
            allIncoming.copyOfRange(0, 5),
            allIncoming.copyOfRange(5, 23),
            allIncoming.copyOfRange(23, allIncoming.size),
        )
        val listener = RecordingListener()
        val gpsPublisherFactory = TestCarLifeGpsPublisherFactory()
        val session = NativeCarLifeSession(
            activity = activity,
            usbDevice = usbDevice(),
            listener = listener,
            streamFactory = CarLifeUsbStreamFactory { _: UsbManager, _: UsbDevice? ->
                stream
            },
            handshake = CarLifeHandshake(config()),
            projectionFactory = TestCarLifeProjectionFactory,
            gpsPublisherFactory = gpsPublisherFactory,
        )

        session.start()

        assertTrue(listener.firstVideo.await(3, TimeUnit.SECONDS))
        val sentServices = synchronized(stream.sent) {
            stream.sent
                .map { CarLifeFrameCodec.decode(it).serviceType }
                .filterNot { it == CarLifeService.VIDEO_HEARTBEAT }
        }
        assertEquals(
            listOf(
                CarLifeService.HU_PROTOCOL_VERSION,
                CarLifeService.HU_STATISTICS,
                CarLifeService.HU_FEATURE_CONFIG_RESPONSE,
                CarLifeService.HU_DEVICE_INFO,
                CarLifeService.HU_CAR_DATA_SUBSCRIBE_RESPONSE,
                CarLifeService.HU_AUTHENTICATION_RESULT_ACK,
                CarLifeService.VIDEO_ENCODER_INIT,
                CarLifeService.HU_THEME_CHANGE,
                CarLifeService.CARLIFE_DATA_SUBSCRIBE,
                CarLifeService.CAR_GPS,
                CarLifeService.VIDEO_ENCODER_START,
                CarLifeService.CARLIFE_DATA_SUBSCRIBE_START,
            ),
            sentServices,
        )
        val themeFrame = synchronized(stream.sent) {
            stream.sent
                .map(CarLifeFrameCodec::decode)
                .single { it.serviceType == CarLifeService.HU_THEME_CHANGE }
        }
        assertArrayEquals(byteArrayOf(0x08, 0x00), themeFrame.payload)
        assertEquals(1, listener.attachedCount)
        assertEquals(1, listener.establishedCount)
        assertEquals(listOf(0, 30, 70), listener.progress)
        assertNull(listener.failure)
        assertEquals(1, gpsPublisherFactory.publisher.startCount)
        assertEquals(listOf(true, false), gpsPublisherFactory.publisher.reportingChanges)

        assertTrue(session.sendHardKey(CarLifeHardKeyCode.NEXT_TRACK))
        val hardKey = synchronized(stream.sent) {
            stream.sent
                .map(CarLifeFrameCodec::decode)
                .first { it.serviceType == CarLifeService.TOUCH_HARD_KEY }
        }
        assertEquals(CarLifeChannel.TOUCH, hardKey.channel)
        assertArrayEquals(byteArrayOf(0x08, 0x10), hardKey.payload)

        session.close()
        assertEquals(1, gpsPublisherFactory.publisher.closeCount)
        assertTrue(stream.closed)
        assertEquals(
            CarLifeService.CARLIFE_DATA_SUBSCRIBE_STOP,
            synchronized(stream.sent) {
                CarLifeFrameCodec.decode(stream.sent.last()).serviceType
            },
        )
    }

    private fun config(): CarLifeHandshakeConfig =
        CarLifeHandshakeConfig(
            statistics = CarLifeStatisticsInfo(
                cuid = "GeekPlay",
                versionName = "test",
                versionCode = 1,
                channel = "test",
                connectCount = 1,
                connectSuccessCount = 1,
                connectTimeMillis = 0,
            ),
            deviceInfo = CarLifeDeviceInfo(os = "Android", model = "E01"),
            videoEncoderInfo = CarLifeVideoEncoderInfo(1920, 720, 30),
            featureConfig = CarLifeFeatureConfigList(
                listOf(CarLifeFeatureConfig("CONNECT_TYPE", 2)),
            ),
            vehicleInfo = CarLifeVehicleInfoList(
                listOf(CarLifeVehicleInfo(CarLifeVehicleModule.GPS, supportFlag = 1)),
            ),
        )

    private fun command(serviceType: Int, payload: ByteArray): CarLifeFrame =
        CarLifeFrame(
            channel = CarLifeChannel.COMMAND,
            serviceType = serviceType,
            payload = payload,
        )

    private fun usbDevice(): UsbDevice =
        Shadow.newInstanceOf(UsbDevice::class.java).also { device ->
            ReflectionHelpers.setField(device, "mName", "test-accessory")
            ReflectionHelpers.setField(device, "mVendorId", 0x18d1)
            ReflectionHelpers.setField(device, "mProductId", 0x2d00)
        }

    private class BlockingAfterVersionMatchStream(
        private val versionMatch: ByteArray,
    ) : BlockingDuplexByteStream {
        private val releaseRead = CountDownLatch(1)
        private var versionOffset = 0
        val heartbeatSent = CountDownLatch(1)
        val sent = mutableListOf<ByteArray>()
        @Volatile var closed = false

        override fun send(data: ByteArray) {
            synchronized(sent) {
                sent += data.copyOf()
            }
            if (
                CarLifeFrameCodec.decode(data).serviceType ==
                CarLifeService.VIDEO_HEARTBEAT
            ) {
                heartbeatSent.countDown()
            }
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            synchronized(this) {
                if (versionOffset < versionMatch.size) {
                    val count = minOf(maxBytes, versionMatch.size - versionOffset)
                    return versionMatch.copyOfRange(versionOffset, versionOffset + count).also {
                        versionOffset += count
                    }
                }
            }
            releaseRead.await()
            return if (closed) ByteArray(0) else null
        }

        override fun close() {
            closed = true
            releaseRead.countDown()
        }
    }

    private class FakeStream(vararg chunks: ByteArray) : BlockingDuplexByteStream {
        private val incoming = ArrayDeque(chunks.toList())
        val sent = mutableListOf<ByteArray>()
        @Volatile var closed = false

        override fun send(data: ByteArray) {
            synchronized(sent) {
                sent += data.copyOf()
            }
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (closed) return ByteArray(0)
            val next = synchronized(incoming) { incoming.pollFirst() }
            if (next == null) {
                Thread.sleep(timeoutMillis.coerceAtMost(10))
                return null
            }
            if (next.size <= maxBytes) return next
            synchronized(incoming) {
                incoming.addFirst(next.copyOfRange(maxBytes, next.size))
            }
            return next.copyOf(maxBytes)
        }

        override fun close() {
            closed = true
        }
    }

    private class RecordingListener : CarLifeSessionListener {
        val firstVideo = CountDownLatch(1)
        val progress = mutableListOf<Int>()
        var attachedCount = 0
        var establishedCount = 0
        @Volatile var failure: Throwable? = null

        override fun onAttached() {
            attachedCount++
        }

        override fun onProgress(progressPercent: Int) {
            progress += progressPercent
        }

        override fun onEstablished() {
            establishedCount++
        }

        override fun onFirstVideoPacket() {
            firstVideo.countDown()
        }

        override fun onDetached() = Unit
        override fun onAuthenticationFailed() = Unit
        override fun onVersionUnsupported() = Unit

        override fun onRuntimeFailure(error: Throwable) {
            failure = error
            firstVideo.countDown()
        }
    }
}
