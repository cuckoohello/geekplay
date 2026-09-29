package com.shilapi.xcertplay.network

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import java.io.Closeable
import java.lang.reflect.Array as ReflectArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Read-only lookup for the iPhone MAC over the E01 ECARX Bluetooth services.
 *
 * Standard [android.bluetooth.BluetoothAdapter] returns an empty bond database on E01 because
 * the vendor stack does not sync it. HFP and A2DP profiles exposed by ecarx.bluetooth.service
 * do report the phone that GOC is currently talking to, so their intersection is a reliable
 * indicator of the paired iPhone address.
 */
class EcarxConnectedIphoneLookup(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val classLoader = runCatching {
        appContext.createPackageContext(
            SERVICE_PACKAGE,
            Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
        ).classLoader
    }.getOrNull()

    private val hfpConnection = ProfileConnection()
    private val a2dpConnection = ProfileConnection()
    private var bound = false

    fun ensureBound() {
        if (bound) return
        bindProfile(HFP_CLASS, hfpConnection)
        bindProfile(A2DP_CLASS, a2dpConnection)
        bound = true
    }

    /** Blocks up to [timeoutMillis] for both HFP and A2DP to report a connected iPhone. */
    fun connectedAddress(timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): String? {
        ensureBound()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val hfpApi = hfpConnection.awaitApi(remaining(deadline)) ?: return null
        val a2dpApi = a2dpConnection.awaitApi(remaining(deadline)) ?: return null
        val hfp = queryConnectedAddresses(hfpApi)
        val a2dp = queryConnectedAddresses(a2dpApi)
        return hfp.intersect(a2dp).singleOrNull()
    }

    override fun close() {
        if (!bound) return
        runCatching { appContext.unbindService(hfpConnection) }
        runCatching { appContext.unbindService(a2dpConnection) }
        bound = false
    }

    private fun bindProfile(className: String, connection: ServiceConnection) {
        val intent = Intent().setComponent(ComponentName(SERVICE_PACKAGE, className))
        runCatching { appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
    }

    private fun queryConnectedAddresses(api: Any): Set<String> {
        val method = api.javaClass.methods.firstOrNull {
            it.name == "getConnectedDevices" && it.parameterTypes.isEmpty()
        } ?: return emptySet()
        val raw = runCatching { method.invoke(api) }.getOrNull() ?: return emptySet()
        val devices = when {
            raw is Collection<*> -> raw.toList()
            raw.javaClass.isArray ->
                (0 until ReflectArray.getLength(raw)).map { ReflectArray.get(raw, it) }
            else -> listOf(raw)
        }
        return devices.mapNotNullTo(mutableSetOf()) { device ->
            device ?: return@mapNotNullTo null
            runCatching {
                device.javaClass.methods.firstOrNull {
                    it.name == "getAddress" && it.parameterTypes.isEmpty()
                }?.invoke(device)?.toString()?.uppercase()
            }.getOrNull()
        }
    }

    private inner class ProfileConnection : ServiceConnection {
        @Volatile private var api: Any? = null
        private val ready = CountDownLatch(1)

        fun awaitApi(remainingMillis: Long): Any? {
            if (remainingMillis <= 0) return api
            ready.await(remainingMillis, TimeUnit.MILLISECONDS)
            return api
        }

        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val descriptor = runCatching { binder.interfaceDescriptor }.getOrNull()
            val loader = classLoader
            api = if (descriptor != null && loader != null) {
                runCatching {
                    val stub = loader.loadClass("$descriptor\$Stub")
                    stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                }.getOrNull()
            } else {
                null
            }
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            api = null
        }
    }

    private companion object {
        const val SERVICE_PACKAGE = "ecarx.bluetooth.service"
        const val HFP_CLASS = "ecarx.bluetooth.service.hfp.HeadsetService"
        const val A2DP_CLASS = "ecarx.bluetooth.service.a2dp.A2dpService"
        const val DEFAULT_TIMEOUT_MILLIS = 3_000L

        fun remaining(deadlineNanos: Long): Long {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) return 0
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
        }
    }
}
