package com.geekplay

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives only public Android Bluetooth connection facts. */
class AndroidBluetoothAutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = androidBluetoothConnectionState(intent) ?: return
        val application =
            context.applicationContext as? ProjectionHostApplication ?: return
        if (connected) {
            val pending = goAsync()
            application.wirelessProjectionAutoStartCoordinator.onTrustedBluetoothConnected(pending::finish)
        } else application.wirelessProjectionAutoStartCoordinator.onTrustedBluetoothDisconnected()
    }
}

internal fun isAndroidBluetoothConnected(intent: Intent): Boolean =
    androidBluetoothConnectionState(intent) == true

internal fun androidBluetoothConnectionState(intent: Intent): Boolean? =
    when (intent.action) {
        BluetoothDevice.ACTION_ACL_CONNECTED -> true
        BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
        -> when (intent.getIntExtra(
            BluetoothProfile.EXTRA_STATE,
            -1,
        )) {
            BluetoothProfile.STATE_CONNECTED -> true
            BluetoothProfile.STATE_DISCONNECTED -> false
            else -> null
        }
        else -> null
    }
