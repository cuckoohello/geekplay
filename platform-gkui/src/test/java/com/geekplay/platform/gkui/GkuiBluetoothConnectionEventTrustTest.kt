package com.geekplay.platform.gkui

import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 26, 28])
class GkuiBluetoothConnectionEventTrustTest {
    @Test
    fun missingOrUserInstalledPackageBroadcastsNeverLoadCodeOrReadExtras() {
        for (flags in listOf(null, 0)) {
            val context = context(flags)
            val changes = mutableListOf<Boolean>()
            GkuiBluetoothConnectionEventSource(context, changes::add).use { source ->
                val receiver = ReflectionHelpers.getField<BroadcastReceiver>(source, "receiver")
                val intent = object : Intent(ACTION) {
                    override fun getIntExtra(name: String, defaultValue: Int): Int = error("Untrusted extras must not be unpacked")
                }
                receiver.onReceive(context, intent)
                assertTrue(changes.isEmpty())
            }
            assertEquals(0, context.codeContextRequests)
        }
    }

    @Test
    fun trustedSystemBroadcastsStillDeliverConnectionChangesAndIgnoreMalformedExtras() {
        val context = context(ApplicationInfo.FLAG_SYSTEM)
        val changes = mutableListOf<Boolean>()
        GkuiBluetoothConnectionEventSource(context, changes::add).use { source ->
            val receiver = ReflectionHelpers.getField<BroadcastReceiver>(source, "receiver")
            receiver.onReceive(context, Intent(ACTION).putExtra(STATE, BluetoothProfile.STATE_CONNECTED))
            receiver.onReceive(context, object : Intent(ACTION) {
                override fun getIntExtra(name: String, defaultValue: Int): Int = throw android.os.BadParcelableException("bad extras")
            })
            receiver.onReceive(context, Intent(ACTION).putExtra(STATE, BluetoothProfile.STATE_DISCONNECTED))
            assertEquals(listOf(true, false), changes)
            assertEquals(3, context.codeContextRequests)
        }
    }

    private fun context(flags: Int?): TrackingContext {
        val base = RuntimeEnvironment.getApplication()
        val manager = shadowOf(base.packageManager)
        manager.removePackage(GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE)
        if (flags != null) manager.installPackage(PackageInfo().apply {
            packageName = GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE
            applicationInfo = ApplicationInfo().apply { packageName = GkuiRuntimeVerifier.ECARX_BLUETOOTH_PACKAGE; this.flags = flags }
        })
        return TrackingContext(base)
    }

    private class TrackingContext(base: Context) : ContextWrapper(base) {
        var codeContextRequests = 0
        override fun getApplicationContext(): Context = this
        override fun createPackageContext(packageName: String, flags: Int): Context {
            codeContextRequests++
            return baseContext
        }
    }

    private companion object {
        const val ACTION = "ecarx.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
        const val STATE = "ecarx.bluetooth.profile.extra.STATE"
    }
}
