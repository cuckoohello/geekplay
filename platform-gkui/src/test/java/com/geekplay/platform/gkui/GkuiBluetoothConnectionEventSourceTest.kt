package com.geekplay.platform.gkui

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GkuiBluetoothConnectionEventSourceTest {
    @Test
    fun acceptsOnlyConnectedEcarxProfileChanges() {
        assertTrue(
            isGkuiBluetoothConnected(
                "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED",
                BluetoothProfile.STATE_CONNECTED,
            ),
        )
        assertTrue(
            isGkuiBluetoothConnected(
                "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
                BluetoothProfile.STATE_CONNECTED,
            ),
        )
        assertFalse(
            isGkuiBluetoothConnected(
                "ecarx.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED",
                BluetoothProfile.STATE_DISCONNECTED,
            ),
        )
        assertFalse(
            isGkuiBluetoothConnected(
                "android.bluetooth.device.action.ACL_CONNECTED",
                BluetoothProfile.STATE_CONNECTED,
            ),
        )
    }
}
