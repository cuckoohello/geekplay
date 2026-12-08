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
    eligibleAddresses: Set<String>,
): WirelessAutoConnectDevice? =
    device.takeIf {
        phase == ProjectionPhase.IDLE &&
            device.method == policyMethod && methodEnabled &&
            eligibleAddresses.any { it.equals(device.bluetoothAddress, ignoreCase = true) }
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
    private val maintenanceActive: () -> Boolean = { false },
) {
    private val appContext = context.applicationContext
    private val launchLock = Any()
    private val attemptedAddresses = mutableSetOf<String>()
    private var userDisconnectGeneration = 0L
    private var evaluationInProgress = false

    fun onHostOpened(canStart: (ConnectionMethodKey) -> Boolean) = scheduleEvaluation(canStart) {}

    fun onTrustedBluetoothConnected(onComplete: () -> Unit = {}) =
        scheduleEvaluation(canStartInForeground = null, onComplete = onComplete)

    private fun scheduleEvaluation(
        canStartInForeground: ((ConnectionMethodKey) -> Boolean)?,
        onComplete: () -> Unit,
    ) {
        val background = canStartInForeground == null
        val disconnectGeneration = synchronized(launchLock) {
            if (background && evaluationInProgress) {
                onComplete()
                return
            }
            // The serial worker queues a foreground check behind a Bluetooth event rather than dropping it.
            if (background) evaluationInProgress = true
            userDisconnectGeneration
        }
        try {
            worker.execute {
                try {
                    evaluate(canStartInForeground, disconnectGeneration)
                } catch (error: Throwable) {
                    if (error is Error) throw error
                    Log.w(
                        TAG,
                        "Wireless projection auto-start evaluation failed=" +
                            error.javaClass.simpleName,
                    )
                } finally {
                    if (background) synchronized(launchLock) { evaluationInProgress = false }
                    onComplete()
                }
            }
        } catch (error: RuntimeException) {
            if (background) synchronized(launchLock) { evaluationInProgress = false }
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

    private fun evaluate(
        canStartInForeground: ((ConnectionMethodKey) -> Boolean)?,
        disconnectGeneration: Long,
    ) {
        val foreground = canStartInForeground != null
        if (foreground && (projectionApplication.phase != ProjectionPhase.IDLE ||
                projectionApplication.userDisconnected)) return
        if (maintenanceActive()) return
        val currentSettings = settings()
        val remembered = devices.devices()
        if (foreground && remembered.none {
                registrations.wirelessAutoStartPolicy(it.method)?.startOnHostOpen == true
            }) return
        val liveAddresses = mutableSetOf<String>()
        val candidates = remembered.groupBy(WirelessAutoConnectDevice::method).flatMap { (method, records) ->
            val policy = registrations.wirelessAutoStartPolicy(method) ?: return@flatMap emptyList()
            val peers = bluetoothFactory.create(appContext).use { adapter ->
                if (adapter.readiness() != WirelessBluetoothReadiness.READY) return
                adapter.devices(LIVE_DEVICE_TIMEOUT_MILLIS, policy.bluetoothEndpoint)
            }
            val connected = peers.filter { it.connected }.map { it.address.uppercase(Locale.US) }.toSet()
            liveAddresses += connected
            // Android can open RFCOMM to an exact paired peer; OEM adapters still supply their own evidence.
            val eligible = if (foreground && policy.startOnHostOpen) peers.map { it.address }.toSet() else connected
            records.mapNotNull { device ->
                wirelessProjectionAutoStartDecision(projectionApplication.phase, device, policy.method,
                    currentSettings.projection.isMethodEnabled(method), eligible)
            }
        }
        synchronized(launchLock) {
            if (userDisconnectGeneration != disconnectGeneration) return
            // A profile disconnect is not a phone disconnect while another profile remains connected.
            attemptedAddresses.retainAll(liveAddresses)
        }
        // There is no automatic multi-phone priority or protocol fallback.
        val device = candidates.singleOrNull() ?: return
        val policy = registrations.wirelessAutoStartPolicy(device.method) ?: return
        if (foreground && !policy.startOnHostOpen) return
        callbackExecutor.execute {
            if (devices.devices().none { it == device } || projectionApplication.phase != ProjectionPhase.IDLE ||
                !settings().projection.isMethodEnabled(device.method) || maintenanceActive()) return@execute
            if (foreground && (projectionApplication.userDisconnected || canStartInForeground?.invoke(device.method) != true)) return@execute
            val canLaunch = synchronized(launchLock) {
                if (userDisconnectGeneration != disconnectGeneration) return@synchronized false
                val firstBluetoothAttempt = attemptedAddresses.add(device.bluetoothAddress)
                // Android can silently block a background launch; don't let it block a foreground one.
                foreground || firstBluetoothAttempt
            }
            if (!canLaunch) return@execute
            if (projectionApplication.userDisconnected && !projectionApplication.allowExplicitConnection()) return@execute
            try {
                policy.selectDevice(appContext, device.bluetoothAddress)
                reloadDiscovery(device.method)
                Log.i(TAG, "Starting ${device.method} from ${if (foreground) "foreground" else "Bluetooth"}")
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
