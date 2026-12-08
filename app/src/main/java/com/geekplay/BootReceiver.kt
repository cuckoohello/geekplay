package com.geekplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
internal sealed interface BootLaunchTarget {
    data object None : BootLaunchTarget
    data object ProjectionLauncher : BootLaunchTarget
}

internal fun bootLaunchTarget(
    autoStartEnabled: Boolean,
): BootLaunchTarget = when {
    autoStartEnabled -> BootLaunchTarget.ProjectionLauncher
    else -> BootLaunchTarget.None
}

/** Starts the selected projection host after boot when the user has enabled startup. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val hostApplication =
            context.applicationContext as? ProjectionHostApplication ?: return
        val target = bootLaunchTarget(
            autoStartEnabled = hostApplication.settingsStore
                .load().product
                .host
                .autoStartOnBoot,
        )
        val launch = when (target) {
            BootLaunchTarget.None -> return
            BootLaunchTarget.ProjectionLauncher ->
                Intent(context, ProjectionLauncherActivity::class.java)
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
