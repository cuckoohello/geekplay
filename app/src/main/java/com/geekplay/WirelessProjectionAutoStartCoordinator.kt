package com.geekplay

import android.content.Context
import android.content.Intent
import android.util.Log
import com.geekplay.application.ProjectionPhase
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.ProductSettings
import com.geekplay.configuration.WirelessAutoConnectDevice
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothReadiness
import java.util.concurrent.Executor
import java.util.Locale

internal fun wirelessProjectionAutoStartDecision(
    phase: ProjectionPhase,
    device: WirelessAutoConnectDevice,
    policyMethod: ConnectionMethodKey,
    methodEnabled: Boolean,
    connectedAddresses: Set<String>,
): WirelessAutoConnectDevice? =
    device.takeIf {
        phase == ProjectionPhase.IDLE &&
            device.method == policyMethod && methodEnabled &&
            connectedAddresses.any { it.equals(device.bluetoothAddress, ignoreCase = true) }
    }

internal class WirelessProjectionAutoStartCoordinator(
    context: Context,
    private val projectionApplication: ProjectionApplication,
    private val settings: () -> ProductSettings,
    private val registrations: HostProtocolRegistrationCatalog,
    private val bluetoothFactory: WirelessBluetoothAdapterFactory,
    private val devices: WirelessAutoConnectDeviceStore,
    private val worker: Executor,
    private val callbackExecutor: Executor = Executor { it.run() },
    private val reloadDiscovery: (ConnectionMethodKey) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val launchLock = Any()
    private val attemptedAddresses = mutableSetOf<String>()
    private var userDisconnectGeneration = 0L
    private var evaluationInProgress = false

    fun onTrustedBluetoothConnected(onComplete: () -> Unit = {}) {
        synchronized(launchLock) {
            if (evaluationInProgress) {
                onComplete()
                return
            }
            evaluationInProgress = true
        }
        try {
            worker.execute {
                try {
                    evaluate()
                } catch (error: Throwable) {
                    if (error is Error) throw error
                    Log.w(
                        TAG,
                        "Wireless projection auto-start evaluation failed=" +
                            error.javaClass.simpleName,
                    )
                } finally {
                    synchronized(launchLock) { evaluationInProgress = false }
                    onComplete()
                }
            }
        } catch (error: RuntimeException) {
            synchronized(launchLock) { evaluationInProgress = false }
            onComplete()
            throw error
        }
    }

    fun onTrustedBluetoothDisconnected() {
        onTrustedBluetoothConnected()
    }

    fun onUserDisconnected() {
        val remembered = devices.devices()
        synchronized(launchLock) {
            userDisconnectGeneration++
            attemptedAddresses.addAll(remembered.map { it.bluetoothAddress })
        }
    }

    private fun evaluate() {
        val disconnectGeneration = synchronized(launchLock) { userDisconnectGeneration }
        val currentSettings = settings()
        val remembered = devices.devices()
        val liveAddresses = mutableSetOf<String>()
        val candidates = remembered.groupBy(WirelessAutoConnectDevice::method).flatMap { (method, records) ->
            val policy = registrations.wirelessAutoStartPolicy(method) ?: return@flatMap emptyList()
            val connected = bluetoothFactory.create(appContext).use { adapter ->
                if (adapter.readiness() != WirelessBluetoothReadiness.READY) return
                adapter.devices(LIVE_DEVICE_TIMEOUT_MILLIS, policy.bluetoothEndpoint)
                    .filter { it.connected }.map { it.address.uppercase(Locale.US) }.toSet()
            }
            liveAddresses += connected
            records.mapNotNull { device ->
                wirelessProjectionAutoStartDecision(projectionApplication.phase, device, policy.method,
                    currentSettings.projection.isMethodEnabled(method), connected)
            }
        }
        // A profile disconnect is not a phone disconnect while another profile remains connected.
        synchronized(launchLock) { attemptedAddresses.retainAll(liveAddresses) }
        // There is no automatic multi-phone priority or protocol fallback.
        val device = candidates.singleOrNull() ?: return
        val policy = registrations.wirelessAutoStartPolicy(device.method) ?: return
        if (!synchronized(launchLock) { attemptedAddresses.add(device.bluetoothAddress) }) return
        callbackExecutor.execute {
            if (synchronized(launchLock) { userDisconnectGeneration != disconnectGeneration }) return@execute
            if (devices.devices().none { it == device } || projectionApplication.phase != ProjectionPhase.IDLE ||
                !settings().projection.isMethodEnabled(device.method)) return@execute
            if (projectionApplication.userDisconnected && !projectionApplication.allowExplicitConnection()) return@execute
            try {
                policy.selectDevice(appContext, device.bluetoothAddress)
                reloadDiscovery(device.method)
                appContext.startActivity(Intent(appContext, ProjectionHostActivity::class.java)
                .putProjectionLaunchTarget(
                    ProjectionLaunchTarget(
                        device.method,
                        ProjectionLaunchTrigger.WIRELESS_AUTO_START,
                    ),
                )
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
                )
            } catch (error: RuntimeException) {
                Log.w(TAG, "Wireless projection auto-start failed", error)
                android.widget.Toast.makeText(appContext, com.geekplay.ui.host.R.string.host_settings_auto_devices_start_failed,
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private companion object {
        private const val LIVE_DEVICE_TIMEOUT_MILLIS = 3_000L
        private const val TAG = "ProjectionAutoStart"
    }
}
