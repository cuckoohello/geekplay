package com.geekplay.platform.gkui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.geekplay.network.WirelessBluetoothDevice
import java.io.Closeable
import java.lang.reflect.Array as ReflectArray
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal interface GkuiConnectedPhoneLookup : Closeable {
    fun connectedDevices(
        timeoutMillis: Long,
        requirement: GkuiConnectedPhoneRequirement,
    ): List<WirelessBluetoothDevice>

    fun connectedAudioProfiles(timeoutMillis: Long): GkuiAudioProfileSnapshot
}

internal enum class GkuiConnectedPhoneRequirement {
    ALL_AUDIO_PROFILES,
    ANY_AUDIO_PROFILE,
}

internal data class GkuiAudioProfileSnapshot(
    val mediaAddresses: Set<String>,
    val phoneAddresses: Set<String>,
)

/**
 * Reads the phone set from the ECARX HFP and A2DP services without linking their framework jar.
 */
internal class EcarxConnectedPhoneLookup(
    context: Context,
) : GkuiConnectedPhoneLookup {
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

    override fun connectedDevices(
        timeoutMillis: Long,
        requirement: GkuiConnectedPhoneRequirement,
    ): List<WirelessBluetoothDevice> {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        ensureBound()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val hfpApi = hfpConnection.awaitApi(remainingMillis(deadline))
        val a2dpApi = a2dpConnection.awaitApi(remainingMillis(deadline))
        val adapterApi = adapterConnection.awaitApi(remainingMillis(deadline))
        return connectedDevicesFromProfileApis(
            hfpApi = hfpApi,
            a2dpApi = a2dpApi,
            requirement = requirement,
        ) { address -> adapterApi?.let { queryRemoteDeviceName(it, address) } }
    }

    override fun connectedAudioProfiles(timeoutMillis: Long): GkuiAudioProfileSnapshot {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        ensureBound()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val hfpApi = hfpConnection.awaitApi(remainingMillis(deadline))
        val a2dpApi = a2dpConnection.awaitApi(remainingMillis(deadline))
        return connectedAudioProfilesFromApis(hfpApi, a2dpApi)
    }

    override fun close() {
        if (!bound) return
        runCatching { appContext.unbindService(hfpConnection) }
        runCatching { appContext.unbindService(a2dpConnection) }
        runCatching { appContext.unbindService(adapterConnection) }
        bound = false
    }

    private fun ensureBound() {
        if (bound) return
        bindProfile(HFP_CLASS, hfpConnection)
        bindProfile(A2DP_CLASS, a2dpConnection)
        bindProfile(ADAPTER_CLASS, adapterConnection)
        bound = true
    }

    private fun bindProfile(className: String, connection: ServiceConnection) {
        val intent = Intent().setComponent(ComponentName(SERVICE_PACKAGE, className))
        runCatching { appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
    }

    private inner class ProfileConnection : ServiceConnection {
        @Volatile private var api: Any? = null
        private val ready = CountDownLatch(1)

        fun awaitApi(timeoutMillis: Long): Any? {
            if (timeoutMillis > 0) {
                try {
                    ready.await(timeoutMillis, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            return api
        }

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null) {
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
            }
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            api = null
        }
    }

    private companion object {
        const val SERVICE_PACKAGE = GkuiHeadUnitResolver.ECARX_BLUETOOTH_PACKAGE
        const val HFP_CLASS = "ecarx.bluetooth.service.hfp.HeadsetService"
        const val A2DP_CLASS = "ecarx.bluetooth.service.a2dp.A2dpService"
        const val ADAPTER_CLASS = "ecarx.bluetooth.service.btservice.AdapterService"
    }
}

internal fun connectedDevicesFromProfileApis(
    hfpApi: Any?,
    a2dpApi: Any?,
    requirement: GkuiConnectedPhoneRequirement =
        GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES,
    resolveRemoteName: (String) -> String? = { null },
): List<WirelessBluetoothDevice> {
    val hfpDevices =
        hfpApi?.let(::queryConnectedDevices).orEmpty()
            .associateBy(WirelessBluetoothDevice::address)
    val a2dpDevices =
        a2dpApi?.let(::queryConnectedDevices).orEmpty()
            .associateBy(WirelessBluetoothDevice::address)
    val addresses = when (requirement) {
        GkuiConnectedPhoneRequirement.ALL_AUDIO_PROFILES ->
            hfpDevices.keys.intersect(a2dpDevices.keys)
        GkuiConnectedPhoneRequirement.ANY_AUDIO_PROFILE ->
            hfpDevices.keys + a2dpDevices.keys
    }
    return addresses
        .map { address ->
            val hfpName = hfpDevices[address]?.name.orEmpty()
            val a2dpName = a2dpDevices[address]?.name.orEmpty()
            val profileName = hfpName.ifBlank { a2dpName }
            WirelessBluetoothDevice(
                address = address,
                name = profileName.ifBlank {
                    resolveRemoteName(address)?.trim().orEmpty()
                },
                connected = true,
            )
        }
        .sortedWith(
            compareBy<WirelessBluetoothDevice> { it.name.lowercase(Locale.US) }
                .thenBy(WirelessBluetoothDevice::address),
        )
}

internal fun connectedAudioProfilesFromApis(
    hfpApi: Any?,
    a2dpApi: Any?,
): GkuiAudioProfileSnapshot =
    GkuiAudioProfileSnapshot(
        mediaAddresses = queryConnectedAddresses(a2dpApi),
        phoneAddresses = queryConnectedAddresses(hfpApi),
    )

internal fun queryRemoteDeviceName(adapterApi: Any, address: String): String? {
    val method = adapterApi.javaClass.methods.firstOrNull {
        it.name == "getBtRemoteDeviceName" &&
            it.parameterTypes.contentEquals(arrayOf(String::class.java))
    } ?: return null
    return runCatching { method.invoke(adapterApi, address) }
        .getOrNull()
        ?.toString()
        ?.takeIf(String::isNotBlank)
}

private fun queryConnectedAddresses(api: Any?): Set<String> =
    api?.let(::queryConnectedDevices)
        ?.mapTo(linkedSetOf(), WirelessBluetoothDevice::address)
        .orEmpty()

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
            ?.let(::normalizeWirelessBluetoothAddress)
            ?: return@mapNotNull null
        WirelessBluetoothDevice(
            address = address,
            name = invokeStringMethod(device, "getName")?.trim().orEmpty(),
            connected = true,
        )
    }
}

private fun invokeStringMethod(target: Any, name: String): String? = runCatching {
    target.javaClass.methods.firstOrNull {
        it.name == name && it.parameterTypes.isEmpty()
    }?.invoke(target)?.toString()
}.getOrNull()

private fun normalizeWirelessBluetoothAddress(value: String): String? =
    com.geekplay.network.normalizeWirelessBluetoothAddress(value)

private fun remainingMillis(deadlineNanos: Long): Long {
    val remaining = deadlineNanos - System.nanoTime()
    if (remaining <= 0) return 0
    return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
}
