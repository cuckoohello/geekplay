package com.geekplay

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import com.geekplay.application.ProjectionPhase
import com.geekplay.configuration.ProjectionSettings
import com.geekplay.projection.ConnectionMethodId
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.projection.ProtocolId
import com.geekplay.recovery.ProjectionRecoveryState
import com.geekplay.recovery.sourceMethodOrNull

internal enum class ProjectionLaunchTrigger {
    USER_OPEN,
    USER_SETTINGS,
    USER_RETURN,
    USER_START,
    USB_ATTACH,
    WIRELESS_AUTO_START,
    RECOVERY_RESUME,
}

internal data class ProjectionLaunchTarget(
    val methodKey: ConnectionMethodKey,
    val trigger: ProjectionLaunchTrigger,
)

internal fun activeProjectionReturnTarget(
    phase: ProjectionPhase,
    activeMethod: ConnectionMethodKey?,
    recoveryState: ProjectionRecoveryState = ProjectionRecoveryState.Idle,
): ProjectionLaunchTarget? =
    when (phase) {
        ProjectionPhase.RUNNING ->
            activeMethod?.let {
                ProjectionLaunchTarget(it, ProjectionLaunchTrigger.USER_RETURN)
            }
        ProjectionPhase.RECOVERING ->
            recoveryState.sourceMethodOrNull()?.let {
                ProjectionLaunchTarget(it, ProjectionLaunchTrigger.RECOVERY_RESUME)
            }
        ProjectionPhase.IDLE,
        ProjectionPhase.STOPPING,
        -> null
    }

internal fun Intent.putProjectionLaunchTarget(
    target: ProjectionLaunchTarget,
): Intent =
    putExtra(EXTRA_LAUNCH_PROTOCOL_ID, target.methodKey.protocol.value)
        .putExtra(EXTRA_LAUNCH_METHOD_ID, target.methodKey.method.value)
        .putExtra(EXTRA_LAUNCH_TRIGGER, target.trigger.name)

internal fun Intent.projectionLaunchTarget(): ProjectionLaunchTarget? {
    return decodeProjectionLaunchTarget(
        protocol = getStringExtra(EXTRA_LAUNCH_PROTOCOL_ID),
        method = getStringExtra(EXTRA_LAUNCH_METHOD_ID),
        trigger = getStringExtra(EXTRA_LAUNCH_TRIGGER),
    )
}

internal fun Bundle.putProjectionLaunchTarget(
    target: ProjectionLaunchTarget,
): Bundle =
    putString(STATE_LAUNCH_PROTOCOL_ID, target.methodKey.protocol.value)
        .let {
            putString(STATE_LAUNCH_METHOD_ID, target.methodKey.method.value)
            putString(STATE_LAUNCH_TRIGGER, target.trigger.name)
            this
        }

internal fun Bundle.projectionLaunchTarget(): ProjectionLaunchTarget? =
    decodeProjectionLaunchTarget(
        protocol = getString(STATE_LAUNCH_PROTOCOL_ID),
        method = getString(STATE_LAUNCH_METHOD_ID),
        trigger = getString(STATE_LAUNCH_TRIGGER),
    )

private fun decodeProjectionLaunchTarget(
    protocol: String?,
    method: String?,
    trigger: String?,
): ProjectionLaunchTarget? {
    protocol ?: return null
    method ?: return null
    trigger ?: return null
    return runCatching {
        ProjectionLaunchTarget(
            methodKey = ConnectionMethodKey(
                ProtocolId(protocol),
                ConnectionMethodId(method),
            ),
            trigger = ProjectionLaunchTrigger.valueOf(trigger),
        )
    }.getOrNull()
}

internal fun Intent.projectionLaunchTargetFor(
    protocolId: ProtocolId,
    vararg triggers: ProjectionLaunchTrigger,
): ProjectionLaunchTarget? {
    val target = projectionLaunchTarget() ?: return null
    return target.takeIf {
        it.methodKey.protocol == protocolId && it.trigger in triggers
    }
}

internal fun ProjectionSettings.applyingLaunchTarget(
    target: ProjectionLaunchTarget,
): ProjectionSettings =
    if (
        target.trigger == ProjectionLaunchTrigger.USB_ATTACH ||
        target.trigger == ProjectionLaunchTrigger.USER_RETURN
    ) {
        this
    } else {
        withMethod(target.methodKey)
    }

internal fun Intent.isUsbProjectionLaunch(methodKey: ConnectionMethodKey): Boolean =
    action == UsbManager.ACTION_USB_DEVICE_ATTACHED &&
        projectionLaunchTarget() ==
        ProjectionLaunchTarget(methodKey, ProjectionLaunchTrigger.USB_ATTACH)

private const val EXTRA_LAUNCH_PROTOCOL_ID =
    "com.geekplay.extra.LAUNCH_PROTOCOL_ID"
private const val EXTRA_LAUNCH_METHOD_ID =
    "com.geekplay.extra.LAUNCH_METHOD_ID"
private const val EXTRA_LAUNCH_TRIGGER =
    "com.geekplay.extra.LAUNCH_TRIGGER"
private const val STATE_LAUNCH_PROTOCOL_ID =
    "host.launch.protocol_id"
private const val STATE_LAUNCH_METHOD_ID =
    "host.launch.method_id"
private const val STATE_LAUNCH_TRIGGER =
    "host.launch.trigger"
