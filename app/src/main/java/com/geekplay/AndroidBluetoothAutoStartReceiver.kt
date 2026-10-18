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
        if (!isAndroidBluetoothConnected(intent)) return
        val application =
            context.applicationContext as? ProjectionHostApplication ?: return
        val pending = goAsync()
        application.wirelessProjectionAutoStartCoordinator.onTrustedBluetoothConnected(
            pending::finish,
        )
    }
}

internal fun isAndroidBluetoothConnected(intent: Intent): Boolean =
    when (intent.action) {
        BluetoothDevice.ACTION_ACL_CONNECTED -> true
        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
        -> intent.getIntExtra(
            BluetoothProfile.EXTRA_STATE,
            BluetoothProfile.STATE_DISCONNECTED,
        ) == BluetoothProfile.STATE_CONNECTED
        else -> false
    }
