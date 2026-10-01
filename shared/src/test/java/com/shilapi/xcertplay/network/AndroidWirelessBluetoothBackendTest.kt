package com.shilapi.xcertplay.network

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class AndroidWirelessBluetoothBackendTest {
    @Test
    @Config(sdk = [31])
    fun deniedNearbyDevicesPermissionReturnsTypedFailure() {
        val application: android.app.Application = RuntimeEnvironment.getApplication()
        shadowOf(application).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val context = application.applicationContext
        val adapter = requireNotNull(BluetoothAdapter.getDefaultAdapter())
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        val backend = AndroidWirelessBluetoothBackend(context, adapter)

        val failure = org.junit.Assert.assertThrows(WirelessBluetoothException::class.java) {
            backend.devices()
        }

        assertEquals(WirelessBluetoothBackendType.ANDROID_RFCOMM, failure.backend)
        assertEquals(WirelessBluetoothFailureKind.PERMISSION_REQUIRED, failure.kind)
    }

    @Test
    @Config(sdk = [23])
    fun disabledAdapterReturnsTypedFailureOnLegacyPermissionModel() {
        val context = RuntimeEnvironment.getApplication().applicationContext
        val adapter = requireNotNull(BluetoothAdapter.getDefaultAdapter())
        shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
        val backend = AndroidWirelessBluetoothBackend(context, adapter)

        val failure = org.junit.Assert.assertThrows(WirelessBluetoothException::class.java) {
            backend.devices()
        }

        assertEquals(WirelessBluetoothFailureKind.ADAPTER_DISABLED, failure.kind)
    }

    @Test
    @Config(sdk = [23])
    fun enabledAdapterWithoutBondedPhonesReturnsEmptyList() {
        val context: Context = RuntimeEnvironment.getApplication().applicationContext
        val adapter = requireNotNull(BluetoothAdapter.getDefaultAdapter())
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)

        assertTrue(AndroidWirelessBluetoothBackend(context, adapter).devices().isEmpty())
    }
}
