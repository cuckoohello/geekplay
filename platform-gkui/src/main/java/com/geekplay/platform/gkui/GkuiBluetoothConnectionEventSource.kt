package com.geekplay.platform.gkui

import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

internal class GkuiBluetoothConnectionEventSource(
    context: Context,
    private val onConnectionChanged: (Boolean) -> Unit,
) : Closeable {
    private val appContext = context.applicationContext
    private val closed = AtomicBoolean(false)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (closed.get()) return
            connectionState(intent)?.let(onConnectionChanged)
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

    private fun connectionState(intent: Intent): Boolean? {
        if (
            intent.action != HEADSET_CONNECTION_STATE_CHANGED &&
            intent.action != A2DP_CONNECTION_STATE_CHANGED
        ) {
            return null
        }
        val vendorContext = runCatching {
            val info = appContext.packageManager.getApplicationInfo(GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE, 0)
            check(GkuiRuntimeVerifier.isSystemApplication(info)) { "ECARX Bluetooth broadcast source is not a system application" }
            appContext.createPackageContext(
                GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
            )
        }.onFailure { Log.w("GeekPlayBluetooth", "ECARX connection broadcast unavailable", it) }.getOrNull() ?: return null
        // E01 broadcasts include an ECARX BluetoothDevice; old Android unpacks the whole Bundle.
        intent.setExtrasClassLoader(vendorContext.classLoader)
        val state = runCatching {
            intent.getIntExtra(EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
        }.onFailure { Log.w("GeekPlayBluetooth", "Could not read ECARX connection state", it) }.getOrNull() ?: return null
        return gkuiBluetoothConnectionState(intent.action, state)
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
    gkuiBluetoothConnectionState(action, state) == true

internal fun gkuiBluetoothConnectionState(action: String?, state: Int): Boolean? =
    if (action in setOf(
        "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
        "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
    )) when (state) {
        BluetoothProfile.STATE_CONNECTED -> true
        BluetoothProfile.STATE_DISCONNECTED -> false
        else -> null
    } else null
