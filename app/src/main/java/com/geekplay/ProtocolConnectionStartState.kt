package com.geekplay

import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ConnectionMethodKind
import com.geekplay.projection.ProtocolId

/**
 * Owns the common host launch gate for one explicitly configured protocol vertical.
 *
 * This state machine knows no CarPlay/CarLife identity or transport implementation. A vertical
 * supplies only its stable protocol and USB method identities; protocol session readiness and
 * recovery remain in the vertical.
 */
internal class ProtocolConnectionStartState(
    private val protocolId: ProtocolId,
    private val usbMethod: ConnectionMethodKey,
    private val onNewAttempt: (ConnectionMethodKind) -> Unit = {},
) {
    private var gate = StartGate.READY
    private var transientMethod: ConnectionMethodKey? = null
    var startRequested: Boolean = false
        private set

    init {
        require(usbMethod.protocol == protocolId) {
            "USB method must belong to ${protocolId.value}"
        }
    }

    val pausedByUser: Boolean
        get() = gate == StartGate.PAUSED

    val wirelessStartRequested: Boolean
        get() = gate == StartGate.WIRELESS_REQUESTED

    val usbLaunch: Boolean
        get() = transientMethod == usbMethod

    fun adopt(target: ProjectionLaunchTarget) {
        require(target.methodKey.protocol == protocolId) {
            "${protocolId.value} cannot adopt ${target.methodKey.protocol.value}/" +
                target.methodKey.method.value
        }
        require(
            target.trigger != ProjectionLaunchTrigger.USB_ATTACH ||
                target.methodKey == usbMethod,
        ) {
            "${protocolId.value} USB attach cannot use ${target.methodKey.method.value}"
        }
        transientMethod = target.methodKey.takeIf {
            target.trigger == ProjectionLaunchTrigger.USB_ATTACH
        }
    }

    fun configure(
        kind: ConnectionMethodKind,
        trigger: ProjectionLaunchTrigger?,
    ) {
        startRequested = trigger in setOf(
            ProjectionLaunchTrigger.USER_START, ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START, ProjectionLaunchTrigger.RECOVERY_RESUME,
        )
        gate = when {
            waitsForExplicitUserStart(kind, trigger) -> StartGate.PAUSED
            requestsImmediateWirelessStart(kind, trigger) ->
                StartGate.WIRELESS_REQUESTED
            else -> StartGate.READY
        }
        if (startRequested && trigger != ProjectionLaunchTrigger.RECOVERY_RESUME) onNewAttempt(kind)
    }

    fun pause() {
        startRequested = false
        gate = StartGate.PAUSED
    }

    fun pauseForHomeSelection() {
        transientMethod = null
        pause()
    }

    fun startFromHome(
        kind: ConnectionMethodKind,
        startsOwnedProtocol: Boolean,
    ) {
        startRequested = startsOwnedProtocol
        transientMethod = null
        gate =
            if (startsOwnedProtocol && kind == ConnectionMethodKind.WIRELESS) {
                StartGate.WIRELESS_REQUESTED
            } else {
                StartGate.READY
            }
        if (startsOwnedProtocol) onNewAttempt(kind)
    }

    fun retry(kind: ConnectionMethodKind) {
        startRequested = true
        gate =
            if (kind == ConnectionMethodKind.WIRELESS) {
                StartGate.WIRELESS_REQUESTED
            } else {
                StartGate.READY
            }
        onNewAttempt(kind)
    }

    fun markStartConsumed() {
        startRequested = false
        if (gate == StartGate.WIRELESS_REQUESTED) gate = StartGate.READY
    }

    fun effectiveMethod(projection: ProjectionSettings): ConnectionMethodKey =
        transientMethod ?: projection.methodKeyFor(protocolId)

    fun projectionForDisplay(projection: ProjectionSettings): ProjectionSettings =
        transientMethod?.let(projection::withMethod) ?: projection

    private enum class StartGate {
        PAUSED,
        READY,
        WIRELESS_REQUESTED,
    }
}

internal fun waitsForExplicitUserStart(
    kind: ConnectionMethodKind,
    trigger: ProjectionLaunchTrigger?,
): Boolean =
    kind == ConnectionMethodKind.WIRELESS &&
        trigger !in setOf(
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
            ProjectionLaunchTrigger.USB_ATTACH,
            ProjectionLaunchTrigger.RECOVERY_RESUME,
            ProjectionLaunchTrigger.USER_RETURN,
        )

internal fun requestsImmediateWirelessStart(
    kind: ConnectionMethodKind,
    trigger: ProjectionLaunchTrigger?,
): Boolean =
    kind == ConnectionMethodKind.WIRELESS &&
        trigger in setOf(
            ProjectionLaunchTrigger.USER_START,
            ProjectionLaunchTrigger.WIRELESS_AUTO_START,
        )
