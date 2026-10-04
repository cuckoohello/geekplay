package com.shilapi.xcertplay.network

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import java.io.Closeable
import java.lang.reflect.Array as ReflectArray
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Read-only lookup for phone-like devices over the E01 ECARX Bluetooth services.
 *
 * Standard [android.bluetooth.BluetoothAdapter] returns an empty bond database on E01 because
 * the vendor stack does not sync it. The intersection of connected HFP and A2DP devices is the
 * reliable set of phones that GOC is currently talking to. The user still chooses which candidate
 * should be used for Wireless CarPlay.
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
    private val adapterConnection = ProfileConnection()
    private var bound = false

    fun ensureBound() {
        if (bound) return
        bindProfile(HFP_CLASS, hfpConnection)
        bindProfile(A2DP_CLASS, a2dpConnection)
        bindProfile(ADAPTER_CLASS, adapterConnection)
        bound = true
    }

    /** Blocks up to [timeoutMillis] for both HFP and A2DP to report connected phone candidates. */
    fun connectedDevices(
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): List<WirelessBluetoothDevice> {
        ensureBound()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val hfpApi = hfpConnection.awaitApi(remaining(deadline)) ?: return emptyList()
        val a2dpApi = a2dpConnection.awaitApi(remaining(deadline)) ?: return emptyList()
        val adapterApi = adapterConnection.awaitApi(remaining(deadline))
        return connectedDevicesFromProfileApis(hfpApi, a2dpApi) { address ->
            adapterApi?.let { queryBtRemoteDeviceName(it, address) }
        }
    }

    fun connectedAudioProfiles(
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ): BluetoothAudioProfileSnapshot {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        ensureBound()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val hfpApi = hfpConnection.awaitApi(remaining(deadline))
        val a2dpApi = a2dpConnection.awaitApi(remaining(deadline))
        return connectedAudioProfilesFromApis(hfpApi, a2dpApi)
    }

    fun connectedAddress(timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): String? =
        connectedDevices(timeoutMillis).singleOrNull()?.address

    override fun close() {
        if (!bound) return
        runCatching { appContext.unbindService(hfpConnection) }
        runCatching { appContext.unbindService(a2dpConnection) }
        runCatching { appContext.unbindService(adapterConnection) }
        bound = false
    }

    private fun bindProfile(className: String, connection: ServiceConnection) {
        val intent = Intent().setComponent(ComponentName(SERVICE_PACKAGE, className))
        runCatching { appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
    }

    private inner class ProfileConnection : ServiceConnection {
        @Volatile private var api: Any? = null
        private val ready = CountDownLatch(1)

        fun awaitApi(remainingMillis: Long): Any? {
            if (remainingMillis <= 0) return api
            ready.await(remainingMillis, TimeUnit.MILLISECONDS)
            return api
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null) {
                ready.countDown()
                return
            }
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

        override fun onServiceDisconnected(name: ComponentName?) {
            api = null
        }
    }

    private companion object {
        const val SERVICE_PACKAGE = "ecarx.bluetooth.service"
        const val HFP_CLASS = "ecarx.bluetooth.service.hfp.HeadsetService"
        const val A2DP_CLASS = "ecarx.bluetooth.service.a2dp.A2dpService"
        const val ADAPTER_CLASS = "ecarx.bluetooth.service.btservice.AdapterService"
        const val DEFAULT_TIMEOUT_MILLIS = 3_000L

        fun remaining(deadlineNanos: Long): Long {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) return 0
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
        }
    }
}

private fun Any?.connectedAddresses(): Set<String> =
    this?.let(::queryConnectedDevices)
        ?.mapTo(linkedSetOf(), WirelessBluetoothDevice::address)
        .orEmpty()

internal fun connectedAudioProfilesFromApis(
    hfpApi: Any?,
    a2dpApi: Any?,
): BluetoothAudioProfileSnapshot = BluetoothAudioProfileSnapshot(
    backend = WirelessBluetoothBackendType.GOC,
    mediaAddresses = a2dpApi.connectedAddresses(),
    phoneAddresses = hfpApi.connectedAddresses(),
)

internal fun connectedDevicesFromProfileApis(
    hfpApi: Any,
    a2dpApi: Any,
    resolveRemoteName: (String) -> String? = { null },
): List<WirelessBluetoothDevice> {
    val hfpDevices = queryConnectedDevices(hfpApi).associateBy(WirelessBluetoothDevice::address)
    val a2dpDevices = queryConnectedDevices(a2dpApi).associateBy(WirelessBluetoothDevice::address)
    return hfpDevices.keys.intersect(a2dpDevices.keys)
        .map { address ->
            val hfpName = hfpDevices.getValue(address).name
            val a2dpName = a2dpDevices.getValue(address).name
            val profileName = hfpName.ifBlank { a2dpName }
            val name = profileName.ifBlank {
                resolveRemoteName(address)?.trim().orEmpty()
            }
            WirelessBluetoothDevice(address = address, name = name)
        }
        .sortedWith(
            compareBy<WirelessBluetoothDevice> { it.name.lowercase(Locale.US) }
                .thenBy(WirelessBluetoothDevice::address),
        )
}

internal fun queryBtRemoteDeviceName(adapterApi: Any, address: String): String? {
    val method = adapterApi.javaClass.methods.firstOrNull {
        it.name == "getBtRemoteDeviceName" &&
            it.parameterTypes.size == 1 &&
            it.parameterTypes[0] == String::class.java
    } ?: return null
    return runCatching { method.invoke(adapterApi, address) }
        .getOrNull()
        ?.toString()
        ?.takeIf { it.isNotBlank() }
}

private fun queryConnectedDevices(api: Any): List<WirelessBluetoothDevice> {
    val method = api.javaClass.methods.firstOrNull {
        it.name == "getConnectedDevices" && it.parameterTypes.isEmpty()
    } ?: return emptyList()
    val raw = runCatching { method.invoke(api) }.getOrNull() ?: return emptyList()
    val devices = when {
        raw is Collection<*> -> raw.toList()
        raw.javaClass.isArray ->
            (0 until ReflectArray.getLength(raw)).map { ReflectArray.get(raw, it) }
        else -> listOf(raw)
    }
    return devices.mapNotNull { device ->
        device ?: return@mapNotNull null
        val address = invokeStringMethod(device, "getAddress")
            ?.trim()
            ?.uppercase(Locale.US)
            ?.takeIf { BLUETOOTH_ADDRESS.matches(it) }
            ?: return@mapNotNull null
        WirelessBluetoothDevice(
            address = address,
            name = invokeStringMethod(device, "getName")?.trim().orEmpty(),
        )
    }
}

private fun invokeStringMethod(target: Any, name: String): String? = runCatching {
    target.javaClass.methods.firstOrNull {
        it.name == name && it.parameterTypes.isEmpty()
    }?.invoke(target)?.toString()
}.getOrNull()

private val BLUETOOTH_ADDRESS =
    Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")
