package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.content.Context
import android.view.View
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.network.WirelessNetworkException
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.IOException
import java.net.InetAddress
import java.time.Duration
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class WirelessCarLifeControllerTest {
    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun wifiDirectBootstrapAttachesProtocolSessionWithPhoneIp() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x0c) + "192.168.49.2".toByteArray(),
            ),
        )
        val controller = controller(statuses, sessionFactory, network, spp)

        awaitController(network) {
            sessionFactory.createCount > 0 &&
                sessionFactory.session.attachedPhoneIp != null
        }
        assertEquals(CarLifeTransport.WIFI_DIRECT, sessionFactory.transport)
        assertTrue(statuses.contains(CarLifeStatus.SppConnected))
        assertEquals("192.168.49.2", sessionFactory.session.attachedPhoneIp)
        assertEquals(
            listOf(
                CarLifeWirelessBootstrapCodec.infoResponse().toList(),
                CarLifeWirelessBootstrapCodec.targetResponse("Android_1234").toList(),
                CarLifeWirelessBootstrapCodec.ipRequest().toList(),
            ),
            spp.sent.map { it.toList() },
        )

        sessionFactory.listener.onAttached()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.NegotiatingProtocol(0), statuses.last())
        sessionFactory.listener.onEstablished()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.PreparingDisplay, statuses.last())
        sessionFactory.listener.onFirstVideoPacket()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.Running, statuses.last())

        controller.close()
        assertEquals(1, sessionFactory.session.closeCount)
    }

    @Test
    fun wifiDirectBootstrapUsesFallbackWhenNetworkOmitsDeviceName() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession(peerDeviceName = null)
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
        )
        val controller = controller(statuses, sessionFactory, network, spp)

        awaitController(network) { spp.sentCount() == 2 }

        assertEquals(
            listOf(
                CarLifeWirelessBootstrapCodec.targetResponse("GeekPlay").toList(),
                CarLifeWirelessBootstrapCodec.ipRequest().toList(),
            ),
            spp.snapshotSent().map { it.toList() },
        )
        controller.close()
    }

    @Test
    fun wifiDirectWaitsForConnectedPeerBeforeRequestingPhoneIp() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession().apply { peerConnected = false }
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
        )
        val controller = controller(statuses, sessionFactory, network, spp)

        awaitController(network) { spp.sentCount() == 2 }
        assertEquals(
            listOf(
                CarLifeWirelessBootstrapCodec.infoResponse().toList(),
                CarLifeWirelessBootstrapCodec.targetResponse("Android_1234").toList(),
            ),
            spp.snapshotSent().map { it.toList() },
        )

        network.peerConnected = true
        awaitCondition { spp.sentCount() == 3 }
        assertEquals(
            CarLifeWirelessBootstrapCodec.ipRequest().toList(),
            spp.snapshotSent().last().toList(),
        )
        controller.close()
    }

    @Test
    fun emptyPhoneIpResponseIsRetriedAfterOneSecond() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_TARGET_REQUEST,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_IP_RESPONSE,
                byteArrayOf(0x0a, 0x00),
            ),
        )
        val controller = controller(statuses, sessionFactory, network, spp)

        awaitController(network) { spp.sentCount() == 4 }
        assertEquals(
            listOf(
                CarLifeWirelessBootstrapCodec.infoResponse().toList(),
                CarLifeWirelessBootstrapCodec.targetResponse("Android_1234").toList(),
                CarLifeWirelessBootstrapCodec.ipRequest().toList(),
                CarLifeWirelessBootstrapCodec.ipRequest().toList(),
            ),
            spp.snapshotSent().map { it.toList() },
        )
        assertEquals(null, sessionFactory.session.attachedPhoneIp)
        controller.close()
    }

    @Test
    fun wirelessStatusAndBluetoothAudioEnableAreConsumedWithoutAdvertisingBtAudio() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_STATUS_RESPONSE,
                byteArrayOf(0x08, 0x02),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_BLUETOOTH_AUDIO_ENABLE,
                ByteArray(0),
            ),
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
        )
        val controller = controller(statuses, sessionFactory, network, spp)

        awaitController(network) {
            controller.lastWirelessStatus == 2 &&
                controller.bluetoothAudioEnabled &&
                spp.sentCount() == 1
        }
        assertEquals(
            listOf(CarLifeWirelessBootstrapCodec.infoResponse().toList()),
            spp.snapshotSent().map { it.toList() },
        )

        controller.close()
        assertEquals(null, controller.lastWirelessStatus)
        assertEquals(false, controller.bluetoothAudioEnabled)
    }

    @Test
    fun hotspotStartsProtocolSessionWithoutSppBootstrap() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        var sppConnectCount = 0
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_HOTSPOT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ ->
                sppConnectCount++
                FakeSppStream()
            },
        )
        shadowOf(activity.mainLooper).idle()

        awaitController(network) { sessionFactory.createCount == 1 }

        assertEquals(CarLifeTransport.WIFI_HOTSPOT, sessionFactory.transport)
        assertEquals(1, sessionFactory.session.startCount)
        assertEquals(0, sppConnectCount)
        assertEquals(null, sessionFactory.session.attachedPhoneIp)
        assertEquals(CarLifeStatus.WaitingForWirelessPhone, statuses.last())

        controller.close()
    }

    @Test
    fun retryAfterDetachRebuildsWirelessNetworkAndProtocolSession() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_HOTSPOT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ -> FakeSppStream() },
        )
        shadowOf(activity.mainLooper).idle()
        awaitController(network) { sessionFactory.createCount == 1 }
        val firstSession = sessionFactory.session

        sessionFactory.listener.onAttached()
        shadowOf(activity.mainLooper).idle()
        sessionFactory.listener.onDetached()
        shadowOf(activity.mainLooper).idle()
        controller.retry()
        awaitController(network) { sessionFactory.createCount == 2 }

        assertEquals(1, firstSession.closeCount)
        assertEquals(1, sessionFactory.session.startCount)
        assertEquals(CarLifeStatus.WaitingForWirelessPhone, statuses.last())
        controller.close()
    }

    @Test
    fun defaultNativeFactorySupportsWifiDirectAndReportsMissingBluetoothPhone() {
        val statuses = mutableListOf<CarLifeStatus>()
        val network = FakeNetworkSession()
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
        )
        shadowOf(activity.mainLooper).idle()

        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED, failure.kind)
        assertEquals("CL-207", failure.code)
        controller.close()
    }

    @Test
    fun phoneDiscoveryTimeoutUsesStableWirelessFailureCode() {
        val statuses = mutableListOf<CarLifeStatus>()
        val network = FakeNetworkSession()
        val sessionFactory = FakeSessionFactory()
        val controller = controller(statuses, sessionFactory, network, FakeSppStream())
        awaitController(network) { sessionFactory.createCount == 1 }

        shadowOf(activity.mainLooper).idleFor(
            Duration.ofMillis(
                WirelessCarLifeController.WIRELESS_DISCOVERY_TIMEOUT_MILLIS + 1,
            ),
        )

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT, failure.kind)
        assertEquals("CL-206", failure.code)
        sessionFactory.listener.onAttached()
        shadowOf(activity.mainLooper).idle()
        assertTrue(statuses.last() is CarLifeStatus.Failed)
        controller.close()
    }

    @Test
    fun wifiDirectPreparationFailureIsRetryableAndDoesNotCreateSession() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession(
            prepareFailure = WirelessNetworkException(
                WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
                "Wi-Fi Direct unavailable",
            ),
        )
        val controller = controller(statuses, sessionFactory, network, FakeSppStream())

        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.HOTSPOT_UNAVAILABLE, failure.kind)
        assertEquals("CL-104", failure.code)
        assertEquals(0, sessionFactory.createCount)
        controller.close()
    }

    @Test
    fun sppConnectionFailureMapsToGocCompatibilityFailure() {
        val statuses = mutableListOf<CarLifeStatus>()
        val network = FakeNetworkSession()
        val sessionFactory = FakeSessionFactory()
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ -> throw IOException("SPP unavailable") },
        )
        shadowOf(activity.mainLooper).idle()

        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.GOC_SPP_UNAVAILABLE, failure.kind)
        controller.close()
    }

    @Test
    fun bluetoothPreconditionFailureDoesNotMapToGocCompatibilityFailure() {
        val statuses = mutableListOf<CarLifeStatus>()
        val network = FakeNetworkSession()
        val sessionFactory = FakeSessionFactory()
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ ->
                throw CarLifeSppPreconditionException("Bluetooth profiles are disconnected")
            },
        )
        shadowOf(activity.mainLooper).idle()

        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.WIRELESS_BLUETOOTH_NOT_CONNECTED, failure.kind)
        controller.close()
    }

    @Test
    fun validationOnlyUsesRepairAddressAndStopsAtFirstBootstrapFrame() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val spp = FakeSppStream(
            CarLifeWirelessBootstrapCodec.frame(
                CarLifeWirelessBootstrapCodec.WIRELESS_INFO_REQUEST,
                ByteArray(0),
            ),
        )
        var requestedAddress: String? = null
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, address ->
                requestedAddress = address
                spp
            },
            sppValidationOnly = true,
            repairBluetoothAddress = "AA:BB:CC:DD:EE:01",
        )
        shadowOf(activity.mainLooper).idle()

        awaitCondition { statuses.contains(CarLifeStatus.SppConnected) }

        assertEquals("AA:BB:CC:DD:EE:01", requestedAddress)
        assertEquals(0, sessionFactory.createCount)
        assertEquals(1L, network.prepared.count)
        assertEquals(
            listOf(CarLifeWirelessBootstrapCodec.infoResponse().toList()),
            spp.sent.map { it.toList() },
        )
        controller.close()
    }

    @Test
    fun sppReadFailureMapsToGocCompatibilityFailure() {
        val statuses = mutableListOf<CarLifeStatus>()
        val network = FakeNetworkSession()
        val sessionFactory = FakeSessionFactory()
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ ->
                FailingSppStream(IOException("GOC SPP read failed"))
            },
        )
        shadowOf(activity.mainLooper).idle()

        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.GOC_SPP_UNAVAILABLE, failure.kind)
        controller.close()
    }

    @Test
    fun detachBeforeProtocolAttachMapsToWirelessNetworkFailure() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val controller = controller(statuses, sessionFactory, network, FakeSppStream())
        awaitController(network) { sessionFactory.createCount == 1 }

        sessionFactory.listener.onDetached()
        shadowOf(activity.mainLooper).idle()

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.NETWORK_DISCONNECTED, failure.kind)
        assertEquals("CL-303", failure.code)
        controller.close()
    }

    @Test
    fun sppReadWatchdogDetectsWifiDirectLoss() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sessionFactory = FakeSessionFactory()
        val network = FakeNetworkSession()
        val controller = controller(statuses, sessionFactory, network, FakeSppStream())
        awaitController(network) { sessionFactory.createCount == 1 }

        network.ready = false
        awaitController(network) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT, failure.kind)
        controller.close()
    }

    @Test
    fun transportIntentValuesRemainStable() {
        assertEquals("usb_aoa", CarLifeTransport.USB_AOA.intentValue)
        assertEquals("wifi_hotspot", CarLifeTransport.WIFI_HOTSPOT.intentValue)
        assertEquals("wifi_direct", CarLifeTransport.WIFI_DIRECT.intentValue)
    }

    private fun controller(
        statuses: MutableList<CarLifeStatus>,
        sessionFactory: FakeSessionFactory,
        network: FakeNetworkSession,
        spp: FakeSppStream,
    ): WirelessCarLifeController {
        val controller = WirelessCarLifeController(
            activity = activity,
            transport = CarLifeTransport.WIFI_DIRECT,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sessionFactory,
            networkFactory = CarLifeWirelessNetworkSessionFactory { network },
            sppFactory = CarLifeSppStreamFactory { _, _ -> spp },
        )
        shadowOf(activity.mainLooper).idle()
        return controller
    }

    private fun awaitController(
        network: FakeNetworkSession,
        condition: () -> Boolean,
    ) {
        assertTrue(network.prepared.await(2, TimeUnit.SECONDS))
        awaitCondition(condition)
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(activity.mainLooper).idle()
            Thread.sleep(10)
        }
        shadowOf(activity.mainLooper).idle()
        assertTrue(condition())
    }

    private class FakeNetworkSession(
        private val prepareFailure: Throwable? = null,
        private val peerDeviceName: String? = " Android_1234 ",
    ) : CarLifeWirelessNetworkSession {
        val prepared = CountDownLatch(1)
        @Volatile var ready = true
        @Volatile var peerConnected = true

        override fun prepare(timeoutMillis: Long): WirelessHotspotInfo {
            prepared.countDown()
            prepareFailure?.let { throw it }
            return WirelessHotspotInfo(
                ssid = "DIRECT-test",
                passphrase = "password",
                security = Iap2WirelessSecurity.WPA_WPA2,
                channel = 149,
                frequencyMHz = 5745,
                bssid = null,
                interfaceName = "p2p0",
                hostAddress = InetAddress.getByName("192.168.49.1"),
                bandLabel = "5 GHz",
                backend = WirelessHotspotBackend.WIFI_P2P,
                peerDeviceName = peerDeviceName,
            )
        }

        override fun isReady(): Boolean = ready
        override fun isPeerConnected(): Boolean = ready && peerConnected
        override fun close() = Unit
    }

    private class FakeSppStream(vararg frames: ByteArray) : BlockingDuplexByteStream {
        private val incoming = ArrayDeque(frames.toList())
        val sent = mutableListOf<ByteArray>()
        @Volatile private var closed = false

        override fun send(data: ByteArray) {
            synchronized(sent) {
                sent += data.copyOf()
            }
        }

        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
            if (closed) return ByteArray(0)
            val frame = synchronized(incoming) { incoming.pollFirst() }
            if (frame == null) {
                Thread.sleep(timeoutMillis.coerceAtMost(10))
                return null
            }
            if (frame.size <= maxBytes) return frame
            synchronized(incoming) {
                incoming.addFirst(frame.copyOfRange(maxBytes, frame.size))
            }
            return frame.copyOf(maxBytes)
        }

        override fun close() {
            closed = true
        }

        fun sentCount(): Int = synchronized(sent) { sent.size }

        fun snapshotSent(): List<ByteArray> = synchronized(sent) {
            sent.map(ByteArray::copyOf)
        }
    }

    private class FailingSppStream(
        private val failure: IOException,
    ) : BlockingDuplexByteStream {
        override fun send(data: ByteArray) = Unit
        override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? = throw failure
        override fun close() = Unit
    }

    private class FakeSessionFactory : CarLifeSessionFactory {
        lateinit var listener: CarLifeSessionListener
        lateinit var transport: CarLifeTransport
        lateinit var session: FakeSession
        var createCount = 0

        override fun create(
            context: Context,
            transport: CarLifeTransport,
            usbDevice: android.hardware.usb.UsbDevice?,
            listener: CarLifeSessionListener,
        ): CarLifeSession {
            createCount++
            this.transport = transport
            this.listener = listener
            session = FakeSession(View(context))
            return session
        }
    }

    private class FakeSession(
        override val projectionView: View,
    ) : CarLifeSession {
        @Volatile var attachedPhoneIp: String? = null
        var startCount = 0
        var closeCount = 0

        override fun start() {
            startCount++
        }

        override fun attachWireless(phoneIp: String) {
            attachedPhoneIp = phoneIp
        }

        override fun onResume() = Unit
        override fun onPause() = Unit

        override fun close() {
            closeCount++
        }
    }
}
