package com.shilapi.xcertplay

import android.content.Context
import android.os.Looper
import android.view.View
import com.shilapi.xcertplay.carlife.CarLifeConnectionController
import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.carlife.CarLifeTransport
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarLifeBackgroundSessionTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    @After
    fun resetSession() {
        CarLifeBackgroundSession.stop()
    }

    @Test
    fun activityReleaseKeepsControllerAndNextActivityAdoptsIt() {
        val factory = RecordingFactory()
        val firstOwner = Any()
        val secondOwner = Any()
        val firstStatuses = mutableListOf<CarLifeStatus>()
        val secondStatuses = mutableListOf<CarLifeStatus>()
        val secondViews = mutableListOf<View?>()
        val request = CarLifeBackgroundRequest(
            transport = CarLifeTransport.WIFI_HOTSPOT,
            sppValidationOnly = false,
            repairBluetoothAddress = null,
        )

        val first = CarLifeBackgroundSession.claim(
            context,
            firstOwner,
            request,
            null,
            firstStatuses::add,
            {},
            factory,
        )
        factory.reportStatus(CarLifeStatus.Running)
        factory.reportView(factory.view)
        CarLifeBackgroundSession.releaseUi(firstOwner)

        assertTrue(CarLifeBackgroundSession.hasSession())
        assertFalse(CarLifeBackgroundSession.isOwner(firstOwner))
        assertEquals(0, factory.controller.closeCount)

        val adopted = CarLifeBackgroundSession.claim(
            context,
            secondOwner,
            request.copy(id = "new-ignored-id"),
            null,
            secondStatuses::add,
            secondViews::add,
            factory,
        )

        assertSame(first, adopted)
        assertEquals(1, factory.createCount)
        assertEquals(listOf(CarLifeStatus.Running), secondStatuses)
        assertEquals(listOf(factory.view), secondViews)
        assertTrue(CarLifeBackgroundSession.isOwner(secondOwner))
    }

    @Test
    fun explicitStopClosesControllerAndRejectsOldResumeToken() {
        val factory = RecordingFactory()
        val request = CarLifeBackgroundRequest(
            transport = CarLifeTransport.WIFI_DIRECT,
            sppValidationOnly = false,
            repairBluetoothAddress = null,
        )
        CarLifeBackgroundSession.claim(
            context,
            Any(),
            request,
            null,
            {},
            {},
            factory,
        )

        assertTrue(CarLifeBackgroundSession.acceptsResume(request.id))
        CarLifeBackgroundSession.stop()

        assertEquals(1, factory.controller.closeCount)
        assertFalse(CarLifeBackgroundSession.hasSession())
        assertFalse(CarLifeBackgroundSession.acceptsResume(request.id))
    }

    @Test
    fun protocolSwitchStopsSessionWithoutAnActivityOwner() {
        val factory = RecordingFactory()
        val request = CarLifeBackgroundRequest(
            transport = CarLifeTransport.WIFI_HOTSPOT,
            sppValidationOnly = false,
            repairBluetoothAddress = null,
        )
        val owner = Any()
        CarLifeBackgroundSession.claim(
            context,
            owner,
            request,
            null,
            {},
            {},
            factory,
        )
        CarLifeBackgroundSession.releaseUi(owner)

        assertTrue(ProjectionSessionCoordinator.hasCarLifeHost())
        ProjectionSessionCoordinator.stopCarLifeForCarPlay()

        assertEquals(1, factory.controller.closeCount)
        assertFalse(CarLifeBackgroundSession.hasSession())
        assertFalse(ProjectionSessionCoordinator.hasCarLifeHost())
    }

    @Test
    fun retryableFailuresUseCappedBackoffAndContinueWithoutUiOwner() {
        val factory = RecordingFactory()
        val owner = Any()
        claim(factory, owner)
        CarLifeBackgroundSession.releaseUi(owner)
        val failure = CarLifeStatus.Failed(
            CarLifeFailure(CarLifeFailureKind.NETWORK_DISCONNECTED),
        )

        for ((index, delayMillis) in listOf(5_000L, 10_000L, 20_000L, 30_000L, 30_000L)
            .withIndex()
        ) {
            factory.reportStatus(failure)
            assertTrue(CarLifeBackgroundSession.isRetryScheduled())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(delayMillis - 1))
            assertEquals(index, factory.controller.retryCount)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
            assertEquals(index + 1, factory.controller.retryCount)
        }

        factory.reportStatus(CarLifeStatus.Running)
        factory.reportStatus(failure)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000L))
        assertEquals(6, factory.controller.retryCount)
    }

    @Test
    fun terminalDetachAndRepairFailuresDoNotRetry() {
        val factory = RecordingFactory()
        claim(factory, Any())

        factory.reportStatus(
            CarLifeStatus.Failed(CarLifeFailure(CarLifeFailureKind.DEVICE_DETACHED)),
        )
        factory.reportStatus(
            CarLifeStatus.Failed(CarLifeFailure(CarLifeFailureKind.AUTHENTICATION_FAILED)),
        )
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        assertEquals(0, factory.controller.retryCount)

        CarLifeBackgroundSession.stop()
        CarLifeBackgroundSession.claim(
            context,
            Any(),
            CarLifeBackgroundRequest(
                transport = CarLifeTransport.WIFI_DIRECT,
                sppValidationOnly = false,
                repairBluetoothAddress = "AA:BB:CC:DD:EE:FF",
            ),
            null,
            {},
            {},
            factory,
        )
        factory.reportStatus(
            CarLifeStatus.Failed(CarLifeFailure(CarLifeFailureKind.NETWORK_DISCONNECTED)),
        )
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))

        assertEquals(0, factory.controller.retryCount)
        assertFalse(CarLifeBackgroundSession.isRetryScheduled())
    }

    @Test
    fun retryNowCancelsPendingAutomaticAttempt() {
        val factory = RecordingFactory()
        claim(factory, Any())
        factory.reportStatus(
            CarLifeStatus.Failed(CarLifeFailure(CarLifeFailureKind.PROTOCOL_TIMEOUT)),
        )

        CarLifeBackgroundSession.retryNow()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))

        assertEquals(1, factory.controller.retryCount)
        assertFalse(CarLifeBackgroundSession.isRetryScheduled())
    }

    private fun claim(factory: RecordingFactory, owner: Any) {
        CarLifeBackgroundSession.claim(
            context,
            owner,
            CarLifeBackgroundRequest(
                transport = CarLifeTransport.WIFI_HOTSPOT,
                sppValidationOnly = false,
                repairBluetoothAddress = null,
            ),
            null,
            {},
            {},
            factory,
        )
    }

    private class RecordingFactory : CarLifeControllerFactory {
        val controller = RecordingController()
        lateinit var reportStatus: (CarLifeStatus) -> Unit
        lateinit var reportView: (View?) -> Unit
        val view: View by lazy { View(RuntimeEnvironment.getApplication()) }
        var createCount = 0

        override fun create(
            context: Context,
            request: CarLifeBackgroundRequest,
            initialDevice: android.hardware.usb.UsbDevice?,
            reportStatus: (CarLifeStatus) -> Unit,
            onProjectionView: (View?) -> Unit,
        ): CarLifeConnectionController {
            assertSame(context.applicationContext, context)
            createCount++
            this.reportStatus = reportStatus
            reportView = onProjectionView
            return controller
        }
    }

    private class RecordingController : CarLifeConnectionController {
        var closeCount = 0
        var retryCount = 0

        override fun retry() {
            retryCount++
        }
        override fun sendHardKey(keyCode: Int): Boolean = true
        override fun onResume() = Unit
        override fun onPause() = Unit
        override fun close() {
            closeCount++
        }
    }
}
