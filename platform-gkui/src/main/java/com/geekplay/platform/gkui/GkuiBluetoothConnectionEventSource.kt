package com.geekplay.platform.gkui

import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

internal class GkuiBluetoothConnectionEventSource(
    context: Context,
    private val onConnected: () -> Unit,
) : Closeable {
    private val appContext = context.applicationContext
    private val closed = AtomicBoolean(false)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (closed.get() || !isConnected(intent)) return
            onConnected()
        }
    }

    init {
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter().apply {
                addAction(HEADSET_CONNECTION_STATE_CHANGED)
                addAction(A2DP_CONNECTION_STATE_CHANGED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { appContext.unregisterReceiver(receiver) }
    }

    private fun isConnected(intent: Intent): Boolean {
        if (
            intent.action != HEADSET_CONNECTION_STATE_CHANGED &&
            intent.action != A2DP_CONNECTION_STATE_CHANGED
        ) {
            return false
        }
        runCatching {
            val vendorContext = appContext.createPackageContext(
                GkuiHeadUnitResolver.ECARX_BLUETOOTH_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
            )
            intent.setExtrasClassLoader(vendorContext.classLoader)
        }
        val state = runCatching {
            intent.getIntExtra(EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
        }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
        return isGkuiBluetoothConnected(intent.action, state)
    }

    private companion object {
        const val HEADSET_CONNECTION_STATE_CHANGED =
            "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
        const val A2DP_CONNECTION_STATE_CHANGED =
            "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
        const val EXTRA_STATE = "ecarx.bluetooth.profile.extra.STATE"
    }
}

internal fun isGkuiBluetoothConnected(action: String?, state: Int): Boolean =
    action in setOf(
        "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
        "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
    ) && state == BluetoothProfile.STATE_CONNECTED
