package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shilapi.xcertplay.system.HeadUnitCapabilityResolver

/**
 * Routes GE13's ordered steering-wheel VR broadcast to Siri only when the user enabled that
 * behavior and an active CarPlay projection owns the foreground. Every other state deliberately
 * falls through to the OEM voice assistant receiver.
 */
class GeelyVrKeyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!HeadUnitCapabilityResolver.read(context).geelyVoiceKey) return
        val eventType = intent.getIntExtra(EXTRA_EVENT_TYPE, INVALID_EXTRA)
        val actionType = intent.getIntExtra(EXTRA_ACTION_TYPE, INVALID_EXTRA)
        if (!GeelyVrKeyRouting.shouldIntercept(
                action = intent.action,
                eventType = eventType,
                actionType = actionType,
                ordered = isOrderedBroadcast,
                projectionForeground = CarPlayBackgroundSession.projectionForeground,
                sessionActive = CarPlayBackgroundSession.active,
                siriEnabled = AirPlayPersistence.loadSteeringWheelSiriEnabled(context),
                gkui = true,
            )
        ) {
            return
        }
        val controller = CarPlayBackgroundSession.snapshot()?.controller ?: return
        if (!controller.requestSiri()) return

        abortBroadcast()
        Log.i(TAG, "GE13 VR key intercepted actionType=$actionType; Siri requested")
    }

    companion object {
        const val ACTION_RVOICEASSIST =
            "ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT"
        const val EXTRA_EVENT_TYPE = "ecarx.extra.ECARX_KEY_EVENT_TYPE"
        const val EXTRA_ACTION_TYPE = "ecarx.extra.ECARX_KEY_ACTION_TYPE"
        internal const val EVENT_TYPE_VOICE_ASSIST = 200231
        internal const val ACTION_SHORT_PRESS = 0
        internal const val ACTION_LONG_PRESS = 1
        private const val INVALID_EXTRA = -1
        private const val TAG = "xcertplay-vr"
    }
}

internal object GeelyVrKeyRouting {
    fun shouldIntercept(
        action: String?,
        eventType: Int,
        actionType: Int,
        ordered: Boolean,
        projectionForeground: Boolean,
        sessionActive: Boolean,
        siriEnabled: Boolean,
        gkui: Boolean = true,
    ): Boolean =
        gkui &&
            action == GeelyVrKeyReceiver.ACTION_RVOICEASSIST &&
            eventType == GeelyVrKeyReceiver.EVENT_TYPE_VOICE_ASSIST &&
            (actionType == GeelyVrKeyReceiver.ACTION_SHORT_PRESS ||
                actionType == GeelyVrKeyReceiver.ACTION_LONG_PRESS) &&
            ordered &&
            projectionForeground &&
            sessionActive &&
            siriEnabled
}
