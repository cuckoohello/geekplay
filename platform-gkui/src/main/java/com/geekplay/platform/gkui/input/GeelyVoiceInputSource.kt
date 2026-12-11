package com.geekplay.platform.gkui.input

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.geekplay.vehicle.input.VehicleInput
import com.geekplay.vehicle.input.VehicleInputSink
import com.geekplay.vehicle.input.VehicleInputSource

class GeelyVoiceInputSource(
    context: Context,
    private val diagnostic: (String) -> Unit = {},
) : VehicleInputSource {
    private val applicationContext = context.applicationContext

    @Volatile
    private var sink: VehicleInputSink? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val eventType = intent.getIntExtra(EXTRA_EVENT_TYPE, INVALID_EXTRA)
            val actionType = intent.getIntExtra(EXTRA_ACTION_TYPE, INVALID_EXTRA)
            if (!GeelyVoiceInputRouting.shouldRoute(
                    action = intent.action,
                    eventType = eventType,
                    actionType = actionType,
                    ordered = isOrderedBroadcast,
                )
            ) {
                return
            }
            if (sink?.submit(VehicleInput.VoiceAssistant) != true) {
                report("Geely voice input left to OEM actionType=$actionType")
                return
            }
            abortBroadcast()
            report("Geely voice input accepted actionType=$actionType")
        }
    }

    @Synchronized
    override fun start(sink: VehicleInputSink): Boolean {
        if (registered) return true
        this.sink = sink
        val filter = IntentFilter(ACTION_RVOICEASSIST).apply {
            priority = RECEIVER_PRIORITY
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        return try {
            registerOrderedReceiver(filter)
            registered = true
            true
        } catch (error: RuntimeException) {
            this.sink = null
            report("Geely voice receiver registration failed: ${error.javaClass.simpleName}")
            false
        }
    }

    /**
     * The OEM sends an ordered broadcast and expects the accepted consumer to abort it. A
     * non-ordered registration reports [BroadcastReceiver.isOrderedBroadcast] as false, which
     * would make [GeelyVoiceInputRouting.shouldRoute] reject every steering-wheel event.
     */
    private fun registerOrderedReceiver(filter: IntentFilter) {
        val scheduler = Handler(Looper.getMainLooper())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.registerReceiver(
                receiver,
                filter,
                null,
                scheduler,
                Context.RECEIVER_EXPORTED,
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            applicationContext.registerReceiver(receiver, filter, null, scheduler)
        }
    }

    @Synchronized
    override fun close() {
        sink = null
        if (registered) runCatching {
            applicationContext.unregisterReceiver(receiver)
        }
        registered = false
    }

    private fun report(message: String) {
        Log.i(TAG, message)
        diagnostic(message)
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
        private const val RECEIVER_PRIORITY = 1_000
        private const val TAG = "geekplay-geely-input"
    }
}

internal object GeelyVoiceInputRouting {
    fun shouldRoute(
        action: String?,
        eventType: Int,
        actionType: Int,
        ordered: Boolean,
    ): Boolean =
        action == GeelyVoiceInputSource.ACTION_RVOICEASSIST &&
            eventType == GeelyVoiceInputSource.EVENT_TYPE_VOICE_ASSIST &&
            actionType in setOf(
                GeelyVoiceInputSource.ACTION_SHORT_PRESS,
                GeelyVoiceInputSource.ACTION_LONG_PRESS,
            ) &&
            ordered
}
