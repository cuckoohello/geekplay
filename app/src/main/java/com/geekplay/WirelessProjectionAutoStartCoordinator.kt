package com.geekplay

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.geekplay.application.ProjectionPhase
import com.geekplay.application.ProjectionApplication
import com.geekplay.configuration.ProductSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothReadiness
import java.util.concurrent.Executor

internal fun wirelessProjectionAutoStartDecision(
    phase: ProjectionPhase,
    selectedMethod: ConnectionMethodKey,
    policyMethod: ConnectionMethodKey,
    policyAllowsStart: Boolean,
): ConnectionMethodKey? =
    selectedMethod.takeIf {
        phase == ProjectionPhase.IDLE &&
            selectedMethod == policyMethod &&
            policyAllowsStart
    }

internal class WirelessProjectionAutoStartCoordinator(
    context: Context,
    private val projectionApplication: ProjectionApplication,
    private val settings: () -> ProductSettings,
    private val registrations: HostProtocolRegistrationCatalog,
    private val bluetoothFactory: WirelessBluetoothAdapterFactory,
    private val worker: Executor,
    private val nowElapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) {
    private val appContext = context.applicationContext
    private val launchLock = Any()
    private var lastLaunchAt = Long.MIN_VALUE
    private var lastEvaluationAt = Long.MIN_VALUE
    private var evaluationInProgress = false

    fun onTrustedBluetoothConnected(onComplete: () -> Unit = {}) {
        synchronized(launchLock) {
            val now = nowElapsedRealtime()
            if (
                evaluationInProgress ||
                lastEvaluationAt != Long.MIN_VALUE &&
                now - lastEvaluationAt < EVALUATION_THROTTLE_MILLIS
            ) {
                onComplete()
                return
            }
            lastEvaluationAt = now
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

    private fun evaluate() {
        if (projectionApplication.userDisconnected) return
        if (projectionApplication.phase != ProjectionPhase.IDLE) return
        val currentSettings = settings()
        val selectedMethod =
            currentSettings.projection.methodKeyFor(
                currentSettings.projection.selectedProtocol,
            )
        if (!currentSettings.projection.isMethodEnabled(selectedMethod)) return
        val policy =
            registrations.wirelessAutoStartPolicy(selectedMethod)
                ?: return
        val connected = bluetoothFactory.create(appContext).use { adapter ->
            if (adapter.readiness() != WirelessBluetoothReadiness.READY) return
            adapter.devices(
                LIVE_DEVICE_TIMEOUT_MILLIS,
                policy.bluetoothEndpoint,
            ).filter { it.connected }
        }
        val decision = wirelessProjectionAutoStartDecision(
            phase = projectionApplication.phase,
            selectedMethod = selectedMethod,
            policyMethod = policy.method,
            policyAllowsStart = policy.canStart(appContext, connected),
        )
        val method = decision ?: return
        if (projectionApplication.userDisconnected) return
        if (!claimLaunch()) return
        if (registrations.registration(method.protocol) == null) return
        appContext.startActivity(
            Intent(appContext, ProjectionHostActivity::class.java)
                .putProjectionLaunchTarget(
                    ProjectionLaunchTarget(
                        method,
                        ProjectionLaunchTrigger.WIRELESS_AUTO_START,
                    ),
                )
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
        )
    }

    private fun claimLaunch(): Boolean = synchronized(launchLock) {
        val now = nowElapsedRealtime()
        if (
            lastLaunchAt != Long.MIN_VALUE &&
            now - lastLaunchAt < DUPLICATE_LAUNCH_WINDOW_MILLIS
        ) {
            false
        } else {
            lastLaunchAt = now
            true
        }
    }

    private companion object {
        private const val LIVE_DEVICE_TIMEOUT_MILLIS = 3_000L
        private const val EVALUATION_THROTTLE_MILLIS = 3_000L
        private const val DUPLICATE_LAUNCH_WINDOW_MILLIS = 10_000L
        private const val TAG = "ProjectionAutoStart"
    }
}
