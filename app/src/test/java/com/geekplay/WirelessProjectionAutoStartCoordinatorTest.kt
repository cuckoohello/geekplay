package com.geekplay

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.SettingsDocument
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothBackendType
import com.geekplay.network.WirelessBluetoothConnection
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothEndpoint
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.projection.ProtocolSettingsSnapshot
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28], application = android.app.Application::class)
class WirelessProjectionAutoStartCoordinatorTest {
    @Test fun allProtocolsOffPreventBluetoothAndForegroundAutoStart() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.persistence.value = rig.persistence.value.copy(product = rig.persistence.value.product.copy(
            projection = rig.persistence.value.product.projection
                .withProtocolEnabled(CarPlayConnectionMethods.USB.protocol, false)
                .withProtocolEnabled(CarLifeConnectionMethods.USB.protocol, false),
        ))

        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onHostOpened { true }

        assertTrue(rig.launches.isEmpty())
    }

    @Test fun pairingOrSelectionWithoutSuccessNeverStartsProjection() {
        val rig = Rig()
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onHostOpened { true }
        assertTrue(rig.launches.isEmpty())
    }

    @Test fun openingTheAppCanStartARecordedPairedIphoneWithoutAnAudioProfile() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.coordinator.onTrustedBluetoothConnected()
        assertTrue(rig.launches.isEmpty())

        rig.coordinator.onHostOpened { true }

        assertEquals(
            ProjectionLaunchTarget(CarPlayConnectionMethods.WIRELESS, ProjectionLaunchTrigger.WIRELESS_AUTO_START),
            rig.launches.single().projectionLaunchTarget(),
        )
        assertEquals(rig.address, com.geekplay.protocol.carplay.CarPlayWirelessDeviceStore(rig.context).selectedAddress())
    }

    @Test fun openingTheAppDoesNotStartWithoutAnEligiblePeerOrChooseAmongMultiplePhones() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.paired = false
        rig.coordinator.onHostOpened { true }
        assertTrue(rig.launches.isEmpty())

        rig.paired = true
        val otherAddress = "AA:BB:CC:DD:EE:02"
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, otherAddress, "Second iPhone")
        rig.otherPeer = WirelessBluetoothDevice(otherAddress, "Second iPhone", false)
        rig.coordinator.onHostOpened { true }
        assertTrue(rig.launches.isEmpty())
    }

    @Test fun controllerMaintenanceSuppressesBluetoothAutoStart() {
        val rig = Rig(maintenanceActive = { true })
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true

        rig.coordinator.onTrustedBluetoothConnected()

        assertTrue(rig.launches.isEmpty())
    }

    @Test fun openingTheAppDoesNotStartCarlifeOrClearAManualDisconnect() {
        val rig = Rig()
        rig.connected = true
        rig.store.rememberEstablishedSession(CarLifeConnectionMethods.WIFI_DIRECT, rig.address, "Known phone")
        rig.coordinator.onHostOpened { true }
        assertTrue(rig.launches.isEmpty())

        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.application.disconnectByUser()
        rig.connected = false
        rig.coordinator.onHostOpened { true }
        assertTrue(rig.application.userDisconnected)
        assertTrue(rig.launches.isEmpty())
    }

    @Test fun openingTheAppWhileAStartupBluetoothCheckIsQueuedStillChecksForCarPlay() {
        val jobs = mutableListOf<Runnable>()
        val rig = Rig(worker = Executor(jobs::add))
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onHostOpened { true }
        jobs.forEach(Runnable::run)
        assertEquals(CarPlayConnectionMethods.WIRELESS, rig.launches.single().projectionLaunchTarget()?.methodKey)
    }

    @Test fun foregroundCheckDoesNotLaunchIfTheHostIsAlreadyConnecting() {
        val callbacks = mutableListOf<Runnable>()
        val rig = Rig(callbacks = Executor(callbacks::add))
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onHostOpened { rig.launches.isEmpty() }
        callbacks.forEach(Runnable::run)
        assertEquals(CarPlayConnectionMethods.WIRELESS, rig.launches.single().projectionLaunchTarget()?.methodKey)
    }

    @Test fun foregroundCheckStillStartsWhenAndroidDroppedTheBackgroundLaunch() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.deliverActivityStarts = false
        rig.coordinator.onTrustedBluetoothConnected()
        assertTrue(rig.launches.isEmpty())

        rig.deliverActivityStarts = true
        rig.coordinator.onHostOpened { true }

        assertEquals(CarPlayConnectionMethods.WIRELESS, rig.launches.single().projectionLaunchTarget()?.methodKey)
    }

    @Test fun successfulDeviceStartsItsOwnProtocolEvenWhenHomeShowsAnotherProtocol() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.persistence.value = rig.persistence.value.copy(product = rig.persistence.value.product.copy(
            projection = rig.persistence.value.product.projection.withMethod(CarLifeConnectionMethods.WIFI_DIRECT)))
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(CarPlayConnectionMethods.WIRELESS, rig.launches.single().projectionLaunchTarget()?.methodKey)
        assertEquals(rig.address, com.geekplay.protocol.carplay.CarPlayWirelessDeviceStore(rig.context).selectedAddress())
    }

    @Test fun repeatedProfileEventsDoNotRetryUntilThePhoneIsActuallyDisconnected() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onTrustedBluetoothConnected()
        rig.coordinator.onTrustedBluetoothDisconnected()
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(1, rig.launches.size)
        rig.connected = false
        rig.coordinator.onTrustedBluetoothDisconnected()
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(2, rig.launches.size)
    }

    @Test fun manuallyDisconnectedProjectionAndForgottenDevicesDoNotImmediatelyRestart() {
        val rig = Rig()
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.application.disconnectByUser()
        rig.coordinator.onUserDisconnected()
        rig.coordinator.onTrustedBluetoothConnected()
        assertTrue(rig.launches.isEmpty())
        rig.connected = false
        rig.coordinator.onTrustedBluetoothDisconnected()
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(1, rig.launches.size)
        rig.store.forget(CarPlayConnectionMethods.WIRELESS.protocol, rig.address)
        rig.connected = false
        rig.coordinator.onTrustedBluetoothDisconnected()
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(1, rig.launches.size)
    }

    @Test fun queuedAutoStartCannotUndoANewerManualDisconnect() {
        val callbacks = mutableListOf<Runnable>()
        val rig = Rig(Executor(callbacks::add))
        rig.store.rememberEstablishedSession(CarPlayConnectionMethods.WIRELESS, rig.address, "Known iPhone")
        rig.connected = true
        rig.coordinator.onTrustedBluetoothConnected()
        assertEquals(1, callbacks.size)
        rig.application.disconnectByUser()
        rig.coordinator.onUserDisconnected()
        callbacks.single().run()
        assertTrue(rig.launches.isEmpty())
    }

    private class Rig(
        callbacks: Executor = Executor(Runnable::run),
        worker: Executor = Executor(Runnable::run),
        private val maintenanceActive: () -> Boolean = { false },
    ) {
        val address = "AA:BB:CC:DD:EE:01"
        val launches = mutableListOf<Intent>()
        var connected = false
        var paired = true
        var otherPeer: WirelessBluetoothDevice? = null
        var deliverActivityStarts = true
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent) { if (deliverActivityStarts) launches += intent }
        }
        val persistence = FakePersistence()
        val store = WirelessAutoConnectDeviceStore(persistence)
        val application = ProjectionApplication(stopCompletionExecutor = Executor(Runnable::run))
        val coordinator = WirelessProjectionAutoStartCoordinator(context, application,
            settings = { persistence.value.product }, registrations = HostProtocolCatalog.registrations,
            devices = store, worker = worker, callbackExecutor = callbacks,
            maintenanceActive = maintenanceActive,
            bluetoothFactory = WirelessBluetoothAdapterFactory {
                object : WirelessBluetoothAdapter {
                    override val backend = WirelessBluetoothBackendType.ANDROID_RFCOMM
                    override val label = "Test Bluetooth"
                    override fun readiness() = WirelessBluetoothReadiness.READY
                    override fun devices(timeoutMillis: Long, endpoint: WirelessBluetoothEndpoint) =
                        listOfNotNull(WirelessBluetoothDevice(address, "Known iPhone", connected).takeIf { paired }, otherPeer)
                    override fun connect(device: WirelessBluetoothDevice, endpoint: WirelessBluetoothEndpoint): WirelessBluetoothConnection =
                        error("Auto-start must not open a protocol Bluetooth socket")
                }
            })
    }

    private class FakePersistence : SettingsPersistence {
        var value = SettingsDocument(testProductSettings(), ProtocolSettingsSnapshot.EMPTY)
        override fun load() = value
        override fun save(value: SettingsDocument) { this.value = value }
    }
}
