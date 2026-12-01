package com.geekplay

import android.content.Context
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothServiceEndpoints
import com.geekplay.projection.ConnectionMethodDescriptor
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.protocol.carplay.AndroidCarPlayConnectionDiscoveryProvider
import com.geekplay.protocol.carplay.CarPlayConnectionMethods
import com.geekplay.protocol.carplay.CarPlayIntegrationDescriptor
import com.geekplay.protocol.carplay.CarPlaySessionFactory
import com.geekplay.protocol.carplay.CarPlayWirelessDeviceStore
import com.geekplay.protocol.carplay.CarPlayProjectionRecoverySupport
import com.geekplay.protocol.carplay.carPlayRuntimeRegistration
import com.geekplay.protocol.carplay.settings.CarPlaySettingsRegistration
import com.geekplay.protocol.carplay.ui.CarPlayProtocolSettingsContribution
import com.geekplay.ui.host.HostConnectionSetupAction

/**
 * Complete Android-host wiring for CarPlay.
 *
 * The composition root consumes only the resulting aggregate; CarPlay-specific discovery,
 * auto-start, USB matching and presentation copy remain together here.
 */
internal fun carPlayHostProtocolIntegration(): HostProtocolIntegration {
    val registration = object : HostProtocolRegistration {
        override val descriptor = CarPlayIntegrationDescriptor.descriptor
        override fun usbMethod(device: HostUsbDeviceIdentity): ConnectionMethodId? =
            CarPlayIntegrationDescriptor.usbMethod(device.vendorId)

        override fun createCoordinator(
            activity: ProjectionHostActivity,
        ): HostProtocolCoordinator = CarPlayProtocolCoordinator(activity)

        override fun createDiscoveryProviders(
            context: Context,
            bluetoothFactory: WirelessBluetoothAdapterFactory,
        ): List<ConnectionDiscoveryProvider> =
            listOf(
                AndroidCarPlayConnectionDiscoveryProvider(
                    context,
                    bluetoothFactory,
                    CarPlayWirelessDeviceStore(context),
                ),
            )

        override fun protocolDisplayName(context: Context): String =
            context.getString(R.string.settings_protocol_carplay)

        override fun methodDisplayName(
            context: Context,
            method: ConnectionMethodId,
        ): String =
            when (method) {
                CarPlayConnectionMethods.USB.method -> "USB"
                CarPlayConnectionMethods.WIRELESS.method ->
                    context.getString(R.string.host_ui_method_bluetooth)
                else -> super.methodDisplayName(context, method)
            }

        override fun connectionDisplayName(
            context: Context,
            method: ConnectionMethodDescriptor,
        ): String =
            context.getString(
                if (method.kind == ConnectionMethodKind.USB) {
                    R.string.host_ui_wired_carplay
                } else {
                    R.string.host_ui_wireless_carplay
                },
            )

        override fun wiredSettingsTitle(context: Context): String =
            context.getString(R.string.host_settings_wired_carplay)

        override fun wiredSettingsDescription(context: Context): String =
            context.getString(R.string.host_settings_wired_carplay_description)

        override fun connectionHelp(
            context: Context,
            method: ConnectionMethodDescriptor,
        ): String =
            context.getString(
                if (method.kind == ConnectionMethodKind.USB) {
                    R.string.host_ui_wired_help
                } else {
                    R.string.host_ui_wireless_help
                },
            )

        override fun networkModes(
            method: ConnectionMethodId,
        ): Set<WirelessHotspotMode> =
            if (method == CarPlayConnectionMethods.WIRELESS.method) {
                setOf(
                    WirelessHotspotMode.WIFI_P2P,
                    WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
                    WirelessHotspotMode.MANUAL,
                )
            } else {
                emptySet()
            }

        override fun setupAction(
            method: ConnectionMethodId,
        ): HostConnectionSetupAction? =
            HostConnectionSetupAction.OPEN_BLUETOOTH_SETTINGS.takeIf {
                method == CarPlayConnectionMethods.WIRELESS.method
            }

        override fun availableNetworkModes(): List<WirelessHotspotMode> =
            buildList {
                add(WirelessHotspotMode.WIFI_P2P)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    add(WirelessHotspotMode.LOCAL_ONLY_HOTSPOT)
                }
                add(WirelessHotspotMode.MANUAL)
            }
    }
    val autoStart = object : HostWirelessAutoStartPolicy {
        override val protocolId = registration.protocolId
        override val method = CarPlayConnectionMethods.WIRELESS
        override val bluetoothEndpoint = WirelessBluetoothServiceEndpoints.ACCESSORY_CONTROL

        override fun canStart(
            context: Context,
            connectedDevices: List<WirelessBluetoothDevice>,
        ): Boolean =
            CarPlaySessionFactory.hasKnownWirelessController(context) &&
                connectedDevices.isNotEmpty()
    }
    val runtime = object : HostProtocolRuntimeFactory {
        override val protocolId = registration.protocolId

        override fun createRegistration(
            environment: HostProtocolRuntimeEnvironment,
        ) = carPlayRuntimeRegistration { request ->
            CarPlaySessionFactory.create(
                context = environment.context,
                request = request,
                wirelessBluetoothAdapterFactory =
                    environment.platform.projection.wirelessBluetoothFactory,
                headUnitNetworkAdapterFactory =
                    environment.platform.projection.networkFactory,
                navigationAudioAdapter =
                    environment.platform.projection.navigationAudioAdapter,
                navigationGuidanceSink =
                    environment.platform.projection.navigationGuidanceSink,
                vehicleStatusProfile =
                    environment.platform.vehicle.statusProfile,
                vehicleStatusSourceFactory =
                    environment.platform.vehicle.statusSourceFactory,
                networkOwner = environment.retainedNetworkOwner,
            )
        }
    }
    val recovery = object : HostProtocolRecoverySupportFactory {
        override val protocolId = registration.protocolId

        override fun create(context: Context) =
            CarPlayProjectionRecoverySupport(context)
    }
    return HostProtocolIntegration(
        host = registration,
        runtime = runtime,
        freshInstallMethod = CarPlayConnectionMethods.WIRELESS.method,
        freshInstallDefault = true,
        autoStart = autoStart,
        recovery = recovery,
        settings = CarPlaySettingsRegistration,
        settingsUi = CarPlayProtocolSettingsContribution(),
        migrateLegacySettings = { context, snapshot ->
            val key = com.geekplay.protocol.carplay.settings.CarPlaySettings.KEY
            snapshot.with(key, snapshot.require(key).copy(
                safeAreas = com.geekplay.protocol.carplay.CarPlayAssetPersistence.legacySafeAreas(context),
            ))
        },
    )
}
