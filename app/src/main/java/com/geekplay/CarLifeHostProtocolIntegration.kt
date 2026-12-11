package com.geekplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothServiceEndpoints
import com.geekplay.platform.android.network.HeadUnitNetworkException
import com.geekplay.platform.android.network.HeadUnitNetworkFailureReason
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.protocol.carlife.AndroidCarLifeConnectionDiscoveryProvider
import com.geekplay.protocol.carlife.CarLifeConnectionException
import com.geekplay.protocol.carlife.CarLifeConnectionMethods
import com.geekplay.protocol.carlife.CarLifeFailureKind
import com.geekplay.protocol.carlife.CarLifeIntegrationDescriptor
import com.geekplay.protocol.carlife.CarLifeSessionFactory
import com.geekplay.protocol.carlife.CarLifeControllerMaintenanceSupport
import com.geekplay.protocol.carlife.CarLifeUsbInterfaceIdentity
import com.geekplay.protocol.carlife.CarLifeWirelessDeviceStore
import com.geekplay.protocol.carlife.carLifeRuntimeRegistration
import com.geekplay.protocol.carlife.selectCarLifeConnectionMethod
import com.geekplay.protocol.carlife.settings.CarLifeSettingsRegistration
import com.geekplay.protocol.carlife.ui.CarLifeProtocolSettingsContribution
import com.geekplay.ui.host.HostConnectionSetupAction

/**
 * Complete Android-host wiring for CarLife.
 *
 * Exact method semantics and availability stay beside the CarLife integration rather than becoming
 * a protocol matrix in the composition root.
 */
internal fun carLifeHostProtocolIntegration(): HostProtocolIntegration {
    val registration = object : HostProtocolRegistration {
        override val descriptor = CarLifeIntegrationDescriptor.descriptor
        override fun usbMethod(device: HostUsbDeviceIdentity): ConnectionMethodId? =
            CarLifeIntegrationDescriptor.usbMethod(
                vendorId = device.vendorId,
                productId = device.productId,
                interfaces = device.interfaces.map { identity ->
                    CarLifeUsbInterfaceIdentity(
                        classCode = identity.classCode,
                        subclassCode = identity.subclassCode,
                        protocolCode = identity.protocolCode,
                    )
                },
            )

        override fun createCoordinator(
            activity: ProjectionHostActivity,
        ): HostProtocolCoordinator = CarLifeProtocolCoordinator(activity)

        override fun createDiscoveryProviders(
            context: Context,
            bluetoothFactory: WirelessBluetoothAdapterFactory,
        ): List<ConnectionDiscoveryProvider> =
            listOf(
                AndroidCarLifeConnectionDiscoveryProvider(
                    context,
                    bluetoothFactory,
                    CarLifeWirelessDeviceStore(context),
                ),
            )

        override fun protocolDisplayName(context: Context): String =
            context.getString(R.string.settings_protocol_carlife)

        override fun methodDisplayName(
            context: Context,
            method: ConnectionMethodId,
        ): String =
            when (method) {
                CarLifeConnectionMethods.USB.method -> "USB"
                CarLifeConnectionMethods.WIFI_DIRECT.method ->
                    context.getString(R.string.host_ui_method_wifi_direct)
                CarLifeConnectionMethods.HOTSPOT.method ->
                    context.getString(R.string.host_ui_method_hotspot)
                else -> super.methodDisplayName(context, method)
            }

        override fun connectionDisplayName(
            context: Context,
            method: ConnectionMethodDescriptor,
        ): String =
            context.getString(
                if (method.kind == ConnectionMethodKind.USB) {
                    R.string.host_ui_wired_carlife
                } else {
                    R.string.host_ui_wireless_carlife
                },
            )

        override fun wiredSettingsTitle(context: Context): String =
            context.getString(R.string.host_settings_wired_carlife)

        override fun wiredSettingsDescription(context: Context): String =
            context.getString(R.string.host_settings_wired_carlife_description)

        override fun connectionHelp(
            context: Context,
            method: ConnectionMethodDescriptor,
        ): String =
            context.getString(
                if (method.kind == ConnectionMethodKind.USB) {
                    R.string.host_ui_wired_carlife_help
                } else {
                    R.string.host_ui_wireless_carlife_help
                },
            )

        override fun networkModes(
            method: ConnectionMethodId,
        ): Set<WirelessHotspotMode> = CarLifeIntegrationDescriptor.networkModes(method)

        override fun setupAction(
            method: ConnectionMethodId,
        ): HostConnectionSetupAction? =
            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS.takeIf {
                method == CarLifeConnectionMethods.WIFI_DIRECT.method
            }

        override fun availability(
            context: Context,
            method: ConnectionMethodDescriptor,
            settings: ProductSettings,
            wiredDisabledReason: String,
            wirelessDisabledReason: String,
            runtimeEvidence: Map<ConnectionMethodKey, HostMethodAvailability>,
            networkPolicy: HostNetworkPolicy,
        ): HostMethodAvailability {
            val base = super.availability(
                context, method, settings, wiredDisabledReason, wirelessDisabledReason,
                runtimeEvidence, networkPolicy,
            )
            val key = ConnectionMethodKey(descriptor.id, method.id)
            if (!base.available || key != CarLifeConnectionMethods.HOTSPOT || key in runtimeEvidence) return base
            val selected = selectCarLifeConnectionMethod(
                method.id, settings.projection, settings.networkFor(key), networkPolicy.availableModes,
            ) ?: return HostMethodAvailability(false, wirelessDisabledReason)
            val error = networkPolicy.validationError(selected.network) ?: return base
            return HostMethodAvailability(false, ManualHotspotErrorPresenter(context).present(error))
        }

        override fun selectMethod(
            method: ConnectionMethodId,
            current: HostConnectionPreferences,
            availableHotspotModes: List<WirelessHotspotMode>,
        ): HostConnectionPreferences? =
            selectCarLifeConnectionMethod(
                method = method,
                projection = current.projection,
                network = current.network,
                availableHotspotModes = availableHotspotModes,
            )?.let { selected ->
                HostConnectionPreferences(
                    projection = selected.projection,
                    network = selected.network,
                )
            }
    }
    val autoStart = object : HostWirelessAutoStartPolicy {
        override val protocolId = registration.protocolId
        override val method = CarLifeConnectionMethods.WIFI_DIRECT
        override val bluetoothEndpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT

        override fun selectDevice(context: Context, bluetoothAddress: String) {
            val store = CarLifeWirelessDeviceStore(context)
            store.select(store.records().firstOrNull { it.bluetoothAddress == bluetoothAddress }?.id ?: "bt:$bluetoothAddress")
        }

        override fun selectedAddress(context: Context): String? {
            val store = CarLifeWirelessDeviceStore(context)
            return store.records().firstOrNull { it.id == store.selectedId() }?.bluetoothAddress
        }

        override fun deviceListDescription(context: Context): String =
            context.getString(com.geekplay.ui.host.R.string.host_settings_auto_devices_carlife_description)

        override fun emptyListDescription(context: Context): String =
            context.getString(com.geekplay.ui.host.R.string.host_settings_auto_devices_carlife_empty_description)
    }
    val runtime = object : HostProtocolRuntimeFactory {
        override val protocolId = registration.protocolId

        override fun createRegistration(
            environment: HostProtocolRuntimeEnvironment,
        ) = carLifeRuntimeRegistration { request ->
            CarLifeSessionFactory.create(
                context = environment.context,
                request = request,
                beforeConnect = {
                    try {
                        environment.retainedNetworkOwner.releaseRetained()
                    } catch (failure: HeadUnitNetworkException) {
                        if (failure.reason != HeadUnitNetworkFailureReason.RELEASE_FAILED) throw failure
                        throw CarLifeConnectionException(
                            CarLifeFailureKind.NETWORK_RELEASE_FAILED,
                            failure.message.orEmpty(),
                            failure,
                        )
                    }
                },
                navigationAudioAdapter =
                    environment.platform.projection.navigationAudioAdapter,
                navigationGuidanceSink =
                    environment.platform.projection.navigationGuidanceSink,
                locationReportingObserver = environment.locationReportingObserver,
                onWirelessSessionEstablished = { address, name ->
                    environment.onWirelessSessionEstablished(request.connectionMethod, address, name)
                },
            )
        }
    }
    val maintenance = object : HostProtocolMaintenanceSupportFactory {
        override val protocolId = registration.protocolId

        override fun create(context: Context) =
            CarLifeControllerMaintenanceSupport
    }
    return HostProtocolIntegration(
        host = registration,
        runtime = runtime,
        freshInstallMethod = CarLifeConnectionMethods.WIFI_DIRECT.method,
        autoStart = autoStart,
        maintenance = maintenance,
        settings = CarLifeSettingsRegistration,
        settingsUi = CarLifeProtocolSettingsContribution(),
    )
}
