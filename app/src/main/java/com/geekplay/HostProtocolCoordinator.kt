package com.geekplay

import android.content.Intent
import android.content.res.Configuration
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import com.geekplay.application.ConnectionTargetOrigin
import com.geekplay.application.ProjectionApplication
import com.geekplay.media.host.HostProtocolPresentationCatalog
import com.geekplay.media.host.HostProtocolPresentationMountController
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.input.AndroidVehicleInputAdapter
import com.geekplay.projection.ProtocolId
import com.geekplay.projection.ProtocolSettingsSnapshot
import com.geekplay.ui.host.HostUiCatalog
import com.geekplay.ui.host.HostUiMountController
import java.io.Closeable

/** Protocol-owned lifecycle delegate mounted by the one canonical Android host. */
internal interface HostProtocolCoordinator : Closeable {
    val protocolId: ProtocolId

    fun onCreate(intent: Intent)
    fun onNewIntent(intent: Intent) = Unit
    fun onResume() = Unit
    fun onStop() = Unit
    fun onConfigurationChanged(configuration: Configuration) = Unit
    fun onWindowFocusChanged(hasFocus: Boolean) = Unit
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = false
    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = false
}

/**
 * Protocol-neutral product store and Android lifecycle entry point.
 *
 * It owns every cross-protocol host resource exactly once. Protocol delegates retain their typed
 * state machines and presentation behavior, but cannot construct a second product store, settings
 * transaction, presentation owner, UI mount owner or vehicle-input adapter.
 */
internal class HostStore(
    private val activity: ComponentActivity,
    composition: HostComposition,
) : Closeable {
    val applicationContext: android.content.Context = activity.applicationContext
    val productIdentity = composition.productIdentity
    val projectionApplication: ProjectionApplication = composition.projectionApplication
    val settings by lazy {
        HostSettingsController(
            productPersistence = composition.productSettingsStore,
            protocolPersistence = composition.protocolSettingsStore,
            protocolDefaults = composition.protocolSettingsDefaults,
        )
    }
    private val settingsSupportControllerDelegate = lazy {
        HostSettingsSupportController(
            context = activity,
            daytimeRunningLight = composition.daytimeRunningLightCoordinator,
            diagnostics = composition.headUnitDiagnosticsCoordinator,
            maintenance = composition.projectionControllerMaintenanceCoordinator,
            projectionPhase = projectionApplication::phase,
        )
    }
    val settingsSupportController: HostSettingsSupportController
        get() = settingsSupportControllerDelegate.value
    val connectionCommandController = composition.connectionCommandController
    val settingsCommandController = composition.settingsCommandController
    val headUnitNetworkFactory = composition.headUnitNetworkFactory
    val wirelessBluetoothFactory = composition.wirelessBluetoothFactory
    val hostUiCatalog = composition.hostUiCatalog
    val protocolRegistrations = composition.protocolRegistrations
    val protocolCatalog = composition.protocolCatalog
    private val connectionDiscoveryPresenterDelegate = lazy {
        HostConnectionDiscoveryPresenter(
            controller = composition.connectionDiscoveryController,
        ) { target ->
            if (target.origin == ConnectionTargetOrigin.REMEMBERED_NETWORK) {
                activity.getString(
                    R.string.host_connection_device_wifi_history,
                    target.endpointHint.orEmpty(),
                )
            } else {
                activity.getString(R.string.host_connection_device_paired)
            }
        }
    }
    val connectionDiscoveryPresenter: HostConnectionDiscoveryPresenter
        get() = connectionDiscoveryPresenterDelegate.value
    private val vehicleInputAdapterDelegate = lazy {
        AndroidVehicleInputAdapter(sink = projectionApplication)
    }
    val vehicleInputAdapter: AndroidVehicleInputAdapter
        get() = vehicleInputAdapterDelegate.value
    private val presentationMountControllerDelegate = lazy {
        HostProtocolPresentationMountController(
            composition.hostProtocolPresentationCatalog,
        )
    }
    val presentationMountController: HostProtocolPresentationMountController
        get() = presentationMountControllerDelegate.value
    private val uiMountControllerDelegate = lazy {
        HostUiMountController(activity, hostUiCatalog)
    }
    val uiMountController: HostUiMountController
        get() = uiMountControllerDelegate.value

    private var delegate: HostProtocolCoordinator? = null

    val protocolId: ProtocolId
        get() = requireDelegate().protocolId

    fun mount(delegate: HostProtocolCoordinator) {
        check(this.delegate == null) { "HostStore already has a protocol delegate" }
        this.delegate = delegate
    }

    fun onCreate(intent: Intent) = requireDelegate().onCreate(intent)
    fun onNewIntent(intent: Intent) = requireDelegate().onNewIntent(intent)
    fun onResume() = requireDelegate().onResume()
    fun onStop() = requireDelegate().onStop()
    fun onConfigurationChanged(configuration: Configuration) =
        requireDelegate().onConfigurationChanged(configuration)
    fun onWindowFocusChanged(hasFocus: Boolean) =
        requireDelegate().onWindowFocusChanged(hasFocus)

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        vehicleInputAdapter.onKeyEvent(event) || requireDelegate().onKeyDown(keyCode, event)

    fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        vehicleInputAdapter.onKeyEvent(event) || requireDelegate().onKeyUp(keyCode, event)

    override fun close() {
        delegate?.close()
        delegate = null
        settings.discardDraftIfEditing()
        if (connectionDiscoveryPresenterDelegate.isInitialized()) {
            connectionDiscoveryPresenter.close()
        }
        if (vehicleInputAdapterDelegate.isInitialized()) vehicleInputAdapter.reset()
        if (settingsSupportControllerDelegate.isInitialized()) {
            settingsSupportController.close()
        }
        if (presentationMountControllerDelegate.isInitialized()) {
            presentationMountController.close()
        }
        if (uiMountControllerDelegate.isInitialized()) uiMountController.close()
    }

    private fun requireDelegate(): HostProtocolCoordinator =
        checkNotNull(delegate) { "HostStore protocol delegate is not mounted" }
}

internal data class HostComposition(
    val productIdentity: com.geekplay.configuration.ProductIdentity,
    val projectionApplication: ProjectionApplication,
    val productSettingsStore: ProductSettingsPersistence,
    val protocolSettingsStore: ProtocolSettingsPersistence,
    val protocolSettingsDefaults: com.geekplay.projection.ProtocolSettingsSnapshot,
    val connectionDiscoveryController:
        com.geekplay.application.ConnectionDiscoveryController,
    val hostProtocolPresentationCatalog: HostProtocolPresentationCatalog,
    val hostUiCatalog: HostUiCatalog,
    val protocolRegistrations: HostProtocolRegistrationCatalog,
    val protocolCatalog: com.geekplay.projection.ProtocolCatalog,
    val daytimeRunningLightCoordinator: DaytimeRunningLightCoordinator,
    val projectionControllerMaintenanceCoordinator:
        ProjectionControllerMaintenanceCoordinator,
    val headUnitDiagnosticsCoordinator: HeadUnitDiagnosticsCoordinator,
    val connectionCommandController: HostConnectionCommandController,
    val settingsCommandController: HostSettingsCommandController,
    val headUnitNetworkFactory: HeadUnitNetworkAdapterFactory,
    val wirelessBluetoothFactory: WirelessBluetoothAdapterFactory,
)
