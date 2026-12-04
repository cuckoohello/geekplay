package com.geekplay

import android.Manifest
import androidx.activity.ComponentActivity
import com.geekplay.application.ConnectionDiscoveryController
import com.geekplay.application.ConnectionDiscoveryFailure
import com.geekplay.application.ConnectionDiscoveryFailureKind
import com.geekplay.application.ConnectionDiscoveryOutcome
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.application.ConnectionDiscoveryTarget
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.configuration.SettingsDocument
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ConnectionTargetId
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.ui.host.HostConnectionUiState
import java.util.concurrent.Executor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ProjectionHostApplication::class)
class HomeConnectionDiscoveryTest {
    @Test
    fun aConnectionPrerequisiteFailureDoesNotDisableAnEnabledDiscovery() {
        val provider = Provider(CarPlayConnectionMethods.WIRELESS, "Phone")
        withStore(CarPlayConnectionMethods.USB, listOf(provider)) { store, _, state ->
            val unavailable = state.copy(capabilities = state.capabilities.map {
                if (it.methodKey == provider.method) it.copy(available = false, unavailableReason = "Network is not ready") else it
            })
            store.refreshSelectedConnectionCandidates(unavailable)
            assertEquals(1, provider.calls)
        }
    }

    @Test
    fun disabledWirelessDoesNotDiscoverDevicesEvenWhenTheHomeDisplaysItsStatus() {
        for (selected in listOf(CarPlayConnectionMethods.USB, CarLifeConnectionMethods.USB)) {
            val method = if (selected == CarPlayConnectionMethods.USB) CarPlayConnectionMethods.WIRELESS else CarLifeConnectionMethods.WIFI_DIRECT
            val provider = Provider(method, "Phone")
            withStore(selected, listOf(provider), wirelessEnabled = false) { store, _, state ->
                assertFalse(requireNotNull(state.capability(method)).available)
                assertFalse(store.settings.currentProduct.projection.isMethodEnabled(method))
                store.refreshSelectedConnectionCandidates(state)
                assertEquals(0, provider.calls)
            }
        }
    }

    @Test
    fun savedUsbPreferenceStillRefreshesTheWirelessMethodDisplayedByTheHome() {
        val provider = Provider(CarLifeConnectionMethods.WIFI_DIRECT, "Android phone")
        withStore(CarLifeConnectionMethods.USB, listOf(provider)) { store, discovery, state ->
            store.refreshSelectedConnectionCandidates(state)
            assertEquals(1, provider.calls)
            assertEquals("Android phone", discovery.snapshot(provider.method)?.targets?.single()?.deviceName)
            assertEquals(CarLifeConnectionMethods.USB, store.settings.currentProduct.projection.methodKeyFor(provider.method.protocol))
        }
    }

    @Test
    fun setupRefreshUpdatesThePreviewedProtocolInsteadOfTheMountedProtocol() {
        val carPlay = Provider(CarPlayConnectionMethods.WIRELESS, "iPhone")
        val carLife = Provider(CarLifeConnectionMethods.WIFI_DIRECT, "Android phone")
        carPlay.outcome = ConnectionDiscoveryOutcome.Failed(ConnectionDiscoveryFailure(
            ConnectionDiscoveryFailureKind.SETUP_REQUIRED, "bluetooth-disabled",
        ))
        withStore(CarPlayConnectionMethods.WIRELESS, listOf(carPlay, carLife)) { store, discovery, state ->
            discovery.refresh(carPlay.method)
            assertEquals(ConnectionDiscoveryFailureKind.SETUP_REQUIRED, discovery.snapshot(carPlay.method)?.failure?.kind)
            carPlay.outcome = ConnectionDiscoveryOutcome.Completed(carPlay.targets)
            store.refreshSelectedConnectionCandidates(state)
            assertNull(discovery.snapshot(carPlay.method)?.failure)
            assertEquals(2, carPlay.calls)
            assertEquals(0, carLife.calls)
        }
    }

    private fun withStore(
        selected: ConnectionMethodKey,
        providers: List<Provider>,
        wirelessEnabled: Boolean = true,
        verify: (HostStore, ConnectionDiscoveryController, HostConnectionUiState) -> Unit,
    ) {
        val app = RuntimeEnvironment.getApplication() as ProjectionHostApplication
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN,
            Manifest.permission.ACCESS_FINE_LOCATION)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val wireless = if (selected.protocol == CarPlayConnectionMethods.USB.protocol) CarPlayConnectionMethods.WIRELESS else CarLifeConnectionMethods.WIFI_DIRECT
        val document = app.settingsStore.load().let { it.copy(product = it.product.copy(
            projection = it.product.projection.withMethod(selected).withMethodEnabled(wireless, wirelessEnabled))) }
        val persistence = object : SettingsPersistence {
            override fun load() = document
            override fun save(value: SettingsDocument) = Unit
        }
        ConnectionDiscoveryController(providers, Executor(Runnable::run)).use { discovery ->
            HostStore(activity.get(), app.hostComposition().copy(settingsStore = persistence, connectionDiscoveryController = discovery)).use { store ->
                val usb = if (selected.protocol == CarPlayConnectionMethods.USB.protocol) CarPlayConnectionMethods.USB else CarLifeConnectionMethods.USB
                val state = HostConnectionUiState(capabilities = listOf(
                    testHostConnectionCapability(usb.protocol, ConnectionMethodKind.USB, true, methodKey = usb),
                    testHostConnectionCapability(wireless.protocol, ConnectionMethodKind.WIRELESS, wirelessEnabled, methodKey = wireless),
                ))
                verify(store, discovery, state)
            }
        }
        activity.destroy()
    }

    private class Provider(override val method: ConnectionMethodKey, name: String) : ConnectionDiscoveryProvider {
        val targets = listOf(ConnectionDiscoveryTarget(ConnectionTargetId(name), name, ConnectionTargetOrigin.PAIRED_BLUETOOTH))
        var outcome: ConnectionDiscoveryOutcome = ConnectionDiscoveryOutcome.Completed(targets)
        var calls = 0
        override fun cachedTargets(): List<ConnectionDiscoveryTarget> = emptyList()
        override fun selectedTarget(): ConnectionTargetId? = null
        override fun discover(isCancelled: () -> Boolean): ConnectionDiscoveryOutcome { calls++; return outcome }
        override fun persistSelection(target: ConnectionTargetId?) = Unit
    }
}
