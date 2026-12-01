package com.geekplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.recovery.sourceMethodOrNull

internal sealed interface BootLaunchTarget {
    data object None : BootLaunchTarget
    data object ProjectionLauncher : BootLaunchTarget
    data class Recovery(val methodKey: ConnectionMethodKey) : BootLaunchTarget
}

internal fun bootLaunchTarget(
    recoveryMethod: ConnectionMethodKey?,
    autoStartEnabled: Boolean,
): BootLaunchTarget = when {
    recoveryMethod != null -> BootLaunchTarget.Recovery(recoveryMethod)
    autoStartEnabled -> BootLaunchTarget.ProjectionLauncher
    else -> BootLaunchTarget.None
}

/** Starts the selected projection host after boot when the user has enabled startup. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val projectionApplication =
            (context.applicationContext as? ProjectionHostApplication)?.projectionApplication
        val hostApplication =
            context.applicationContext as? ProjectionHostApplication ?: return
        val recoveryMethod =
            if (projectionApplication?.phase == ProjectionPhase.RECOVERING) {
                projectionApplication.recoveryState.sourceMethodOrNull()
            } else {
                null
            }
        val target = bootLaunchTarget(
            recoveryMethod = recoveryMethod,
            autoStartEnabled = hostApplication.settingsStore
                .load().product
                .host
                .autoStartOnBoot,
        )
        val launch = when (target) {
            BootLaunchTarget.None -> return
            BootLaunchTarget.ProjectionLauncher ->
                Intent(context, ProjectionLauncherActivity::class.java)
            is BootLaunchTarget.Recovery -> {
                if (
                    hostApplication.protocolRegistrations
                        .registration(target.methodKey.protocol) == null
                ) {
                    return
                }
                Intent(context, ProjectionHostActivity::class.java)
                    .putProjectionLaunchTarget(
                        ProjectionLaunchTarget(
                            target.methodKey,
                            ProjectionLaunchTrigger.RECOVERY_RESUME,
                        ),
                    )
            }
        }.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        try {
            context.startActivity(launch)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Boot auto-start could not launch projection", error)
        }
    }

    private companion object {
        const val TAG = "geekplay-boot"
    }
}
