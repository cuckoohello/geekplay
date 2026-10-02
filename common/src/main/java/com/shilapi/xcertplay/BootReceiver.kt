package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shilapi.xcertplay.system.E01GocFirmwareManager
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

/** Starts the CarPlay host after boot when the user has enabled the startup option. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val capabilities = HeadUnitCapabilityResolver.read(context)
        E01GocFirmwareManager.clearStateIfUnsupported(context)
        if (
            capabilities.gocFirmwareManagement &&
            E01GocFirmwareManager.repairProgress(context).reconnectPending
        ) {
            launch(
                context,
                Intent(context, E01GocRepairActivity::class.java),
                "GOC repair reconnect",
            )
            return
        }
        if (!AirPlayPersistence.loadAutoStartOnBoot(context)) return

        launch(context, Intent(context, GeekPlayActivity::class.java), "boot auto-start")
    }

    private fun launch(context: Context, intent: Intent, reason: String) {
        intent.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        try {
            context.startActivity(intent)
        } catch (error: RuntimeException) {
            Log.w(TAG, "$reason could not launch", error)
        }
    }

    private companion object {
        const val TAG = "xcertplay-boot"
    }
}
