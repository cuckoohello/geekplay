package com.geekplay

import android.content.Context
import android.os.Build
import com.geekplay.application.ConnectionDiscoveryProvider
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.WirelessHotspotMode
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothDevice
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
import com.geekplay.protocol.carlife.CarLifeProjectionRecoverySupport
import com.geekplay.protocol.carlife.CarLifeUsbInterfaceIdentity
import com.geekplay.protocol.carlife.CarLifeWirelessDeviceStore
import com.geekplay.protocol.carlife.carLifeRuntimeRegistration
import com.geekplay.protocol.carlife.canAutoStartCarLife
import com.geekplay.protocol.carlife.carLifeNetworkModesForApiLevel
import com.geekplay.protocol.carlife.hasUsableCarLifeHotspot
import com.geekplay.protocol.carlife.selectCarLifeConnectionMethod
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

        override fun availableNetworkModes(): List<WirelessHotspotMode> =
            carLifeNetworkModesForApiLevel(Build.VERSION.SDK_INT)

        override fun availability(
            context: Context,
            method: ConnectionMethodDescriptor,
            settings: ProductSettings,
            wiredDisabledReason: String,
            wirelessDisabledReason: String,
            runtimeEvidence: Map<ConnectionMethodKey, HostMethodAvailability>,
        ): HostMethodAvailability {
            val key = ConnectionMethodKey(descriptor.id, method.id)
            if (!settings.projection.isMethodEnabled(key)) {
                return HostMethodAvailability(
                    available = false,
                    reason =
                        if (method.kind == ConnectionMethodKind.USB) {
                            wiredDisabledReason
                        } else {
                            wirelessDisabledReason
                        },
                )
            }
            runtimeEvidence[key]?.let { return it }
            return when (key) {
                CarLifeConnectionMethods.USB -> {
                    HostMethodAvailability(available = true)
                }
                CarLifeConnectionMethods.WIFI_DIRECT ->
                    HostMethodAvailability(available = true)
                CarLifeConnectionMethods.HOTSPOT -> {
                    val available =
                        settings.networkFor(key).hasUsableCarLifeHotspot(
                            carLifeNetworkModesForApiLevel(Build.VERSION.SDK_INT),
                        )
                    HostMethodAvailability(
                        available = available,
                        reason = context.getString(
                            R.string.projection_settings_error_ssid_required,
                        ).takeUnless { available },
                    )
                }
                else -> HostMethodAvailability(
                    available = false,
                    reason = context.getString(
                        com.geekplay.ui.host.R.string
                            .host_settings_connection_unavailable,
                    ),
                )
            }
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

        override fun canStart(
            context: Context,
            connectedDevices: List<WirelessBluetoothDevice>,
        ): Boolean = canAutoStartCarLife(
            records = CarLifeWirelessDeviceStore(context).records(),
            connectedDevices = connectedDevices,
        )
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
            )
        }
    }
    val recovery = object : HostProtocolRecoverySupportFactory {
        override val protocolId = registration.protocolId

        override fun create(context: Context) =
            CarLifeProjectionRecoverySupport
    }
    return HostProtocolIntegration(
        host = registration,
        runtime = runtime,
        freshInstallMethod = CarLifeConnectionMethods.WIFI_DIRECT.method,
        autoStart = autoStart,
        recovery = recovery,
    )
}
