package com.shilapi.xcertplay.carlife

import android.app.Activity
import android.view.View
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessNetworkBlocker
import com.shilapi.xcertplay.network.WirelessNetworkException
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.net.InetAddress
import java.time.Duration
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
    fun hotspotSessionUsesWifiTransportAndAdvancesToRunning() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sdkFactory = FakeSdkFactory()
        val hotspot = FakeHotspotSession()
        val controller = controller(statuses, sdkFactory, hotspot)

        awaitController(hotspot) { sdkFactory.createCount == 1 }
        assertEquals(CarLifeTransport.WIFI_HOTSPOT, sdkFactory.transport)
        assertEquals(CarLifeStatus.WaitingForWirelessPhone, statuses.last())

        sdkFactory.listener.onAttached()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.NegotiatingProtocol(0), statuses.last())
        sdkFactory.listener.onEstablished()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.PreparingDisplay, statuses.last())
        sdkFactory.listener.onFirstVideoPacket()
        shadowOf(activity.mainLooper).idle()
        assertEquals(CarLifeStatus.Running, statuses.last())

        controller.close()
        assertEquals(1, sdkFactory.session.closeCount)
    }

    @Test
    fun phoneDiscoveryTimeoutUsesStableWirelessFailureCode() {
        val statuses = mutableListOf<CarLifeStatus>()
        val hotspot = FakeHotspotSession()
        val sdkFactory = FakeSdkFactory()
        val controller = controller(statuses, sdkFactory, hotspot)
        awaitController(hotspot) { sdkFactory.createCount == 1 }

        shadowOf(activity.mainLooper).idleFor(
            Duration.ofMillis(
                WirelessCarLifeController.WIRELESS_DISCOVERY_TIMEOUT_MILLIS + 1,
            ),
        )

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT, failure.kind)
        assertEquals("CL-206", failure.code)
        sdkFactory.listener.onAttached()
        shadowOf(activity.mainLooper).idle()
        assertTrue(statuses.last() is CarLifeStatus.Failed)
        controller.close()
    }

    @Test
    fun hotspotPreparationFailureIsRetryableAndDoesNotCreateSdk() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sdkFactory = FakeSdkFactory()
        val hotspot = FakeHotspotSession(
            prepareFailure = WirelessNetworkException(
                WirelessNetworkBlocker.HOTSPOT_UNAVAILABLE,
                "hotspot unavailable",
            ),
        )
        val controller = controller(statuses, sdkFactory, hotspot)

        awaitController(hotspot) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.HOTSPOT_UNAVAILABLE, failure.kind)
        assertEquals("CL-104", failure.code)
        assertEquals(0, sdkFactory.createCount)
        controller.close()
    }

    @Test
    fun detachBeforeProtocolAttachMapsToWirelessNetworkFailure() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sdkFactory = FakeSdkFactory()
        val hotspot = FakeHotspotSession()
        val controller = controller(statuses, sdkFactory, hotspot)
        awaitController(hotspot) { sdkFactory.createCount == 1 }

        sdkFactory.listener.onDetached()
        shadowOf(activity.mainLooper).idle()

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.NETWORK_DISCONNECTED, failure.kind)
        assertEquals("CL-303", failure.code)
        controller.close()
    }

    @Test
    fun hotspotWatchdogDetectsSilentNetworkLoss() {
        val statuses = mutableListOf<CarLifeStatus>()
        val sdkFactory = FakeSdkFactory()
        val hotspot = FakeHotspotSession()
        val controller = controller(statuses, sdkFactory, hotspot)
        awaitController(hotspot) { sdkFactory.createCount == 1 }

        hotspot.ready = false
        shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(2_001))
        awaitController(hotspot) { statuses.lastOrNull() is CarLifeStatus.Failed }

        val failure = (statuses.last() as CarLifeStatus.Failed).error
        assertEquals(CarLifeFailureKind.NETWORK_DISCONNECTED, failure.kind)
        controller.close()
    }

    @Test
    fun sdkConnectTypesRemainPinnedToReferenceValues() {
        assertEquals(2, CarLifeTransport.USB_AOA.sdkConnectType)
        assertEquals(5, CarLifeTransport.WIFI_HOTSPOT.sdkConnectType)
    }

    private fun controller(
        statuses: MutableList<CarLifeStatus>,
        sdkFactory: FakeSdkFactory,
        hotspot: FakeHotspotSession,
    ): WirelessCarLifeController {
        val controller = WirelessCarLifeController(
            activity = activity,
            reportStatus = statuses::add,
            onProjectionView = {},
            sessionFactory = sdkFactory,
            hotspotFactory = CarLifeHotspotSessionFactory { hotspot },
        )
        shadowOf(activity.mainLooper).idle()
        return controller
    }

    private fun awaitController(
        hotspot: FakeHotspotSession,
        condition: () -> Boolean,
    ) {
        assertTrue(hotspot.prepared.await(2, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(activity.mainLooper).idle()
            Thread.sleep(10)
        }
        shadowOf(activity.mainLooper).idle()
        assertTrue(condition())
    }

    private class FakeHotspotSession(
        private val prepareFailure: Throwable? = null,
    ) : CarLifeHotspotSession {
        val prepared = CountDownLatch(1)
        var ready = true

        override fun prepare(timeoutMillis: Long): WirelessHotspotInfo {
            prepared.countDown()
            prepareFailure?.let { throw it }
            return WirelessHotspotInfo(
                ssid = "GEELY_TEST",
                passphrase = "password",
                security = Iap2WirelessSecurity.WPA_WPA2,
                channel = 149,
                frequencyMHz = 5745,
                bssid = null,
                interfaceName = "ap0",
                hostAddress = InetAddress.getByName("192.168.43.1"),
                bandLabel = "5 GHz",
                backend = WirelessHotspotBackend.GKUI_LEGACY_SOFT_AP,
            )
        }

        override fun isReady(): Boolean = ready
        override fun close() = Unit
    }

    private class FakeSdkFactory : CarLifeSdkSessionFactory {
        lateinit var listener: CarLifeSdkListener
        lateinit var transport: CarLifeTransport
        lateinit var session: FakeSession
        var createCount = 0

        override fun create(
            context: Activity,
            transport: CarLifeTransport,
            listener: CarLifeSdkListener,
        ): CarLifeSdkSession {
            createCount++
            this.transport = transport
            this.listener = listener
            session = FakeSession(View(context))
            return session
        }
    }

    private class FakeSession(
        override val projectionView: View,
    ) : CarLifeSdkSession {
        var closeCount = 0

        override fun start() = Unit
        override fun onResume() = Unit
        override fun onPause() = Unit

        override fun close() {
            closeCount++
        }
    }
}
