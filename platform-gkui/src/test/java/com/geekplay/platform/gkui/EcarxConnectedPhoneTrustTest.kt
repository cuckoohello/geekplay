package com.geekplay.platform.gkui

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Binder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class EcarxConnectedPhoneTrustTest {
    @Test
    fun missingOrUserInstalledPackagesAreNeverLoadedOrBound() {
        for (flags in listOf(null, 0)) {
            val context = trackingContext(flags)
            EcarxConnectedPhoneLookup(context).use { lookup ->
                assertTrue(lookup.connectedDevices(0, GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE).isEmpty())
                assertEquals(GkuiAudioProfileSnapshot(emptySet(), emptySet()), lookup.connectedAudioProfiles(0))
            }
            assertEquals(0, context.codeContextRequests)
            assertTrue(context.connections.isEmpty())
            assertTrue(context.loadedClasses.isEmpty())
        }
    }

    @Test
    fun trustedPackageAcceptsOnlyTheExpectedServiceComponentAndDescriptor() {
        val context = trackingContext(ApplicationInfo.FLAG_SYSTEM)
        EcarxConnectedPhoneLookup(context).use { lookup ->
            lookup.connectedDevices(0, GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE)
            assertEquals(1, context.codeContextRequests)
            assertEquals(3, context.connections.size)
            val expected = mapOf(
                "ecarx.bluetooth.service.hfp.HeadsetService" to "ecarx.bluetooth.IBluetoothHeadset",
                "ecarx.bluetooth.service.a2dp.A2dpService" to "ecarx.bluetooth.IBluetoothA2dp",
                "ecarx.bluetooth.service.btservice.AdapterService" to "ecarx.bluetooth.IBluetooth",
            )
            context.connections.forEach { (component, connection) ->
                val descriptor = expected.getValue(component.className)
                connection.onServiceConnected(component, binder("untrusted.CustomInterface"))
                connection.onServiceConnected(ComponentName("untrusted.package", component.className), binder(descriptor))
            }
            assertTrue(context.loadedClasses.isEmpty())
            context.connections.forEach { (component, connection) ->
                connection.onServiceConnected(component, binder(expected.getValue(component.className)))
            }
            assertEquals(expected.values.map { "$it\$Stub" }.toSet(), context.loadedClasses.toSet())
        }
    }

    private fun binder(descriptor: String) = Binder().apply { attachInterface(null, descriptor) }

    private fun trackingContext(flags: Int?): TrackingContext {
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
        val connections = mutableListOf<Pair<ComponentName, ServiceConnection>>()
        val loadedClasses = mutableListOf<String>()
        private val loader = object : ClassLoader() {
            override fun loadClass(name: String): Class<*> {
                loadedClasses += name
                throw ClassNotFoundException(name)
            }
        }
        override fun getApplicationContext(): Context = this
        override fun getClassLoader(): ClassLoader = loader
        override fun createPackageContext(packageName: String, flags: Int): Context {
            codeContextRequests++
            return this
        }
        override fun bindService(intent: Intent, connection: ServiceConnection, flags: Int): Boolean {
            connections += requireNotNull(intent.component) to connection
            return true
        }
        override fun unbindService(connection: ServiceConnection) = Unit
    }
}
