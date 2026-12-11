package com.geekplay.protocol.carlife

import com.geekplay.platform.android.network.projectionEvidence

import com.geekplay.network.WirelessBluetoothServiceEndpoints
import android.content.Context
import com.geekplay.network.WirelessBluetoothAdapter
import com.geekplay.network.WirelessBluetoothAdapterFactory
import com.geekplay.network.WirelessBluetoothConnectException
import com.geekplay.network.WirelessBluetoothDevice
import com.geekplay.network.WirelessBluetoothDeviceLookup
import com.geekplay.network.WirelessBluetoothFailureKind
import com.geekplay.network.WirelessBluetoothHandoffResult
import com.geekplay.network.WirelessBluetoothReadiness
import com.geekplay.platform.android.network.HeadUnitNetworkAdapterFactory
import com.geekplay.platform.android.network.HeadUnitNetworkDeadline
import com.geekplay.platform.android.network.HeadUnitNetworkLease
import com.geekplay.platform.android.network.HeadUnitNetworkMode
import com.geekplay.platform.android.network.HeadUnitNetworkRequest
import com.geekplay.platform.android.network.HeadUnitWifiCredentials
import com.geekplay.platform.android.network.HeadUnitWifiSecurity
import com.geekplay.transport.BlockingDuplexByteStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class AndroidCarLifeWirelessEndpointProvider(
    context: Context,
    private val transportMode: CarLifeTransportMode,
    private val network: HeadUnitNetworkRequest,
    private val productDisplayName: String,
    private val selectedCandidate: CarLifeWirelessDeviceRecord?,
    private val networkAdapterFactory: HeadUnitNetworkAdapterFactory,
    private val bluetoothAdapterFactory: WirelessBluetoothAdapterFactory,
    private val onWifiSession: (
        name: String?,
        bluetoothAddress: String?,
        phoneAddress: String,
    ) -> Unit,
) : CarLifeWirelessEndpointProvider {
    @Volatile
    override var connectedBluetoothDevice: WirelessBluetoothDevice? = null
        private set
    private val appContext = context.applicationContext
    private val closed = AtomicBoolean(false)
    private val resourceLock = Any()

    private var networkLease: HeadUnitNetworkLease? = null
    override fun networkEvidence() = synchronized(resourceLock) { networkLease?.endpoint }?.projectionEvidence()
    private var bluetoothAdapter: WirelessBluetoothAdapter? = null
    private var sppStream: BlockingDuplexByteStream? = null
    private var discoverySocket: DatagramSocket? = null
    @Volatile override var networkRestoreFailure: CarLifeConnectionException? = null
        private set

    init {
        require(productDisplayName.isNotBlank() && productDisplayName == productDisplayName.trim())
        require(transportMode != CarLifeTransportMode.USB) {
            "Wireless endpoint provider requires a wireless transport"
        }
    }

    override fun awaitPhoneAddress(onStatus: (CarLifeStatus) -> Unit): String {
        ensureOpen()
        onStatus(CarLifeStatus.PreparingWirelessNetwork)
        val lease = try {
            val request = if (network.mode == HeadUnitNetworkMode.WIFI_DIRECT) {
                network.copy(credentials = wirelessCarLifeP2pCredentials(appContext, productDisplayName))
            } else {
                network
            }
            networkAdapterFactory.create(appContext).acquire(
                request = request,
                deadline = HeadUnitNetworkDeadline.afterMillis(NETWORK_TIMEOUT_MILLIS),
            )
        } catch (error: Throwable) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.WIRELESS_NETWORK_UNAVAILABLE,
                error.message ?: "Could not start the CarLife wireless network",
                error,
            )
        }
        synchronized(resourceLock) {
            if (closed.get()) {
                restoreNetwork(lease)
                throw IOException("Wireless CarLife was cancelled")
            }
            networkLease = lease
        }
        onStatus(
            CarLifeStatus.WirelessNetworkReady(
                ssid = lease.endpoint.credentials.ssid,
                passphrase = lease.endpoint.credentials.passphrase,
                band = lease.endpoint.bandLabel,
                channel = lease.endpoint.channel,
            ),
        )
        onStatus(CarLifeStatus.WaitingForWirelessPhone)
        return when (transportMode) {
            CarLifeTransportMode.WIFI_DIRECT ->
                awaitWifiDirectPhone(lease, onStatus)
            CarLifeTransportMode.WIFI_HOTSPOT ->
                awaitHotspotPhone()
            CarLifeTransportMode.USB -> error("USB cannot use a wireless endpoint")
        }
    }

    override fun completeBluetoothHandoff(
        isCancelled: () -> Boolean,
    ): WirelessBluetoothHandoffResult {
        if (isCancelled()) return WirelessBluetoothHandoffResult.Skipped("cancelled")
        val adapter = bluetoothAdapterForHandoff()
            ?: return WirelessBluetoothHandoffResult.Skipped("bluetooth_adapter_unavailable")
        val device = connectedBluetoothDevice
            ?: selectedBluetoothDevice(adapter)
            ?: singleConnectedAudioPhone(adapter)
            ?: return WirelessBluetoothHandoffResult.Skipped("no_bluetooth_device")
        return adapter.completeHandoff(device, isCancelled)
    }

    private fun bluetoothAdapterForHandoff(): WirelessBluetoothAdapter? =
        synchronized(resourceLock) {
            if (closed.get()) return null
            bluetoothAdapter ?: bluetoothAdapterFactory.create(appContext).also {
                bluetoothAdapter = it
            }
        }

    /**
     * Hotspot discovery learns only the phone's Wi-Fi address, so the Bluetooth peer may be
     * unknown on first use. Release the audio profiles of the single connected phone instead of
     * skipping the handoff entirely.
     */
    private fun singleConnectedAudioPhone(
        adapter: WirelessBluetoothAdapter,
    ): WirelessBluetoothDevice? {
        if (adapter.readiness() != WirelessBluetoothReadiness.READY) return null
        return try {
            adapter.devices(
                timeoutMillis = BLUETOOTH_DEVICE_TIMEOUT_MILLIS,
                endpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT,
            ).singleOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun selectedBluetoothDevice(
        adapter: WirelessBluetoothAdapter,
    ): WirelessBluetoothDevice? {
        val address = selectedCandidate?.bluetoothAddress ?: return null
        return when (
            val lookup = adapter.findDevice(
                address = address,
                timeoutMillis = BLUETOOTH_DEVICE_TIMEOUT_MILLIS,
                endpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT,
            )
        ) {
            is WirelessBluetoothDeviceLookup.Found -> lookup.device
            else -> null
        }
    }

    @Synchronized
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val resources = synchronized(resourceLock) {
            Resources(
                discoverySocket = discoverySocket.also { discoverySocket = null },
                sppStream = sppStream.also { sppStream = null },
                bluetoothAdapter = bluetoothAdapter.also { bluetoothAdapter = null },
                networkLease = networkLease.also { networkLease = null },
            )
        }
        runCatching { resources.discoverySocket?.close() }
        runCatching { resources.sppStream?.close() }
        runCatching { resources.bluetoothAdapter?.close() }
        resources.networkLease?.let(::restoreNetwork)
    }

    private fun restoreNetwork(lease: HeadUnitNetworkLease) {
        networkRestoreFailure = try {
            val outcome = lease.close()
            if (outcome.completed) null else CarLifeConnectionException(
                CarLifeFailureKind.NETWORK_RELEASE_FAILED,
                outcome.failures.joinToString("; ") { "${it.resource}: ${it.detail}" },
            )
        } catch (error: Exception) {
            CarLifeConnectionException(
                CarLifeFailureKind.NETWORK_RELEASE_FAILED,
                error.message ?: "Could not restore the CarLife network",
                error,
            )
        }
    }

    private fun awaitWifiDirectPhone(
        lease: HeadUnitNetworkLease,
        onStatus: (CarLifeStatus) -> Unit,
    ): String {
        val adapter = bluetoothAdapterFactory.create(appContext)
        synchronized(resourceLock) {
            ensureOpen()
            bluetoothAdapter = adapter
        }
        if (adapter.readiness() != WirelessBluetoothReadiness.READY) {
            throw CarLifeConnectionException(
                CarLifeFailureKind.WIRELESS_DEVICE_REQUIRED,
                "Bluetooth must be enabled for the first Wi-Fi Direct handshake",
                wirelessBackend = adapter.backend,
            )
        }
        val selected = resolveBluetoothCandidate(adapter)
        onStatus(CarLifeStatus.WaitingForWirelessPhone)
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(WIRELESS_DISCOVERY_TIMEOUT_MILLIS)
        var attempt = 0
        var lastFailure: Throwable? = null
        while (!closed.get() && attempt < MAX_SPP_CONNECT_ATTEMPTS) {
            attempt += 1
            val remainingMillis = remainingMillis(deadlineNanos)
            if (remainingMillis <= 0) break
            val connection = try {
                adapter.connect(
                    device = selected,
                    endpoint = WirelessBluetoothServiceEndpoints.SERIAL_PORT,
                )
            } catch (error: Throwable) {
                lastFailure = error
                if (!shouldRetryWirelessCarLifeSpp(error, attempt, remainingMillis)) break
                waitForSppRetry(deadlineNanos, attempt)
                continue
            }
            synchronized(resourceLock) {
                ensureOpen()
                sppStream = connection.stream
            }
            var retainConnection = false
            try {
                val result = CarLifeWirelessBootstrap(
                    stream = connection.stream,
                    peerDeviceName = lease.endpoint.peerDeviceName
                        ?.takeIf(String::isNotBlank)
                        ?: lease.endpoint.credentials.ssid,
                    // CarLife 4.0 expects the Wi-Fi Direct capability response used by
                    // production head units, independent of Android GO's
                    // system-selected channel.
                    wifiFrequency = wifiDirectBootstrapFrequency(),
                    isPeerReady = {
                        lease.hasConnectedPeer(
                            HeadUnitNetworkDeadline.afterMillis(PEER_QUERY_TIMEOUT_MILLIS),
                        )
                    },
                    isCancelled = closed::get,
                ).awaitPhoneAddress(remainingMillis)
                connectedBluetoothDevice = selected
                onWifiSession(selected.name, selected.address, result.phoneAddress)
                retainConnection = true
                return result.phoneAddress
            } catch (error: Throwable) {
                lastFailure = error
                if (!shouldRetryWirelessCarLifeSpp(error, attempt, remainingMillis)) break
            } finally {
                if (!retainConnection) {
                    synchronized(resourceLock) {
                        if (sppStream === connection.stream) sppStream = null
                    }
                    runCatching { connection.stream.close() }
                }
            }
            waitForSppRetry(deadlineNanos, attempt)
        }
        ensureOpen()
        val error = lastFailure
            ?: SocketTimeoutException("CarLife wireless bootstrap timed out")
        throw CarLifeConnectionException(
            when {
                error is SocketTimeoutException ->
                    CarLifeFailureKind.WIRELESS_BOOTSTRAP_TIMEOUT
                error is WirelessBluetoothConnectException &&
                    error.kind == WirelessBluetoothFailureKind.DEVICE_NOT_CONNECTED ->
                    CarLifeFailureKind.WIRELESS_DEVICE_REQUIRED
                else -> CarLifeFailureKind.WIRELESS_BOOTSTRAP_FAILED
            },
            error.message ?: "CarLife wireless bootstrap failed",
            error,
            wirelessBackend =
                (error as? WirelessBluetoothConnectException)?.backend ?: adapter.backend,
        )
    }

    private fun waitForSppRetry(deadlineNanos: Long, attempt: Int) {
        ensureOpen()
        val delayMillis = wirelessCarLifeSppRetryDelayMillis(
            attempt = attempt,
            remainingMillis = remainingMillis(deadlineNanos),
        )
        if (delayMillis <= 0) return
        try {
            Thread.sleep(delayMillis)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("CarLife SPP retry was interrupted", error)
        }
    }

    private fun resolveBluetoothCandidate(
        adapter: WirelessBluetoothAdapter,
    ): WirelessBluetoothDevice =
        selectWirelessCarLifeBluetoothCandidate(
            selected = selectedCandidate,
            pairedDevices = adapter.devices(
                BLUETOOTH_DEVICE_TIMEOUT_MILLIS,
                WirelessBluetoothServiceEndpoints.SERIAL_PORT,
            ),
        )

    private fun awaitHotspotPhone(): String {
        val socket = DatagramSocket(null as java.net.SocketAddress?)
        socket.reuseAddress = true
        socket.broadcast = true
        socket.bind(InetSocketAddress(DISCOVERY_PORT))
        synchronized(resourceLock) {
            ensureOpen()
            discoverySocket = socket
        }
        val deadlineNanos = System.nanoTime() +
            TimeUnit.MILLISECONDS.toNanos(WIRELESS_DISCOVERY_TIMEOUT_MILLIS)
        val buffer = ByteArray(MAX_DISCOVERY_BYTES)
        while (!closed.get()) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) {
                throw CarLifeConnectionException(
                    CarLifeFailureKind.WIRELESS_DISCOVERY_TIMEOUT,
                    "No CarLife phone announced itself on UDP $DISCOVERY_PORT",
                )
            }
            socket.soTimeout = TimeUnit.NANOSECONDS.toMillis(remainingNanos)
                .coerceIn(1L, READ_SLICE_MILLIS)
                .toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            }
            val phoneAddress = packet.address.hostAddress ?: continue
            val announcedName = packet.data
                .copyOfRange(packet.offset, packet.offset + packet.length)
                .toString(Charsets.UTF_8)
                .trim()
                .takeIf { name ->
                    name.isNotEmpty() && name.all { it.code in 0x20..0x7e }
                }
                ?.takeUnless { it == HOTSPOT_DISCOVERY_MARKER }
            onWifiSession(
                // Passive discovery has not authenticated a relationship to the previously
                // selected Bluetooth device. Do not overwrite that device's remembered IP.
                announcedName,
                null,
                phoneAddress,
            )
            return phoneAddress
        }
        throw IOException("Wireless CarLife was cancelled")
    }

    private fun ensureOpen() {
        if (closed.get()) throw IOException("Wireless CarLife was cancelled")
    }

    private data class Resources(
        val discoverySocket: DatagramSocket?,
        val sppStream: BlockingDuplexByteStream?,
        val bluetoothAdapter: WirelessBluetoothAdapter?,
        val networkLease: HeadUnitNetworkLease?,
    )

    private companion object {
        const val NETWORK_TIMEOUT_MILLIS = 30_000L
        const val WIRELESS_DISCOVERY_TIMEOUT_MILLIS = 120_000L
        const val BLUETOOTH_DEVICE_TIMEOUT_MILLIS = 5_000L
        const val MAX_SPP_CONNECT_ATTEMPTS = 6
        const val PEER_QUERY_TIMEOUT_MILLIS = 750L
        const val READ_SLICE_MILLIS = 1_000L
        const val DISCOVERY_PORT = 7999
        const val MAX_DISCOVERY_BYTES = 1_024
        const val HOTSPOT_DISCOVERY_MARKER = "CarlifeHost"
    }
}

private fun wirelessCarLifeP2pCredentials(
    context: Context,
    productDisplayName: String,
): HeadUnitWifiCredentials {
    val preferences = context.applicationContext.getSharedPreferences(
        "geekplay_v1_carlife_wireless_network",
        Context.MODE_PRIVATE,
    )
    val passphrase = preferences.getString("passphrase", null)
        ?.takeIf { it.length in 8..63 }
        ?: buildString {
            val random = SecureRandom()
            repeat(16) {
                append(PASSPHRASE_ALPHABET[random.nextInt(PASSPHRASE_ALPHABET.length)])
            }
        }.also { generated ->
            preferences.edit().putString("passphrase", generated).apply()
        }
    return HeadUnitWifiCredentials(
        ssid = carLifeWifiDirectSsid(productDisplayName),
        passphrase = passphrase,
        security = HeadUnitWifiSecurity.WPA2,
    )
}

internal fun carLifeWifiDirectSsid(productDisplayName: String): String {
    require(productDisplayName.isNotBlank() && productDisplayName == productDisplayName.trim())
    return "DIRECT-GP-$productDisplayName"
}

private const val PASSPHRASE_ALPHABET =
    "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

internal fun shouldRetryWirelessCarLifeSpp(
    error: Throwable,
    attempt: Int,
    remainingMillis: Long,
): Boolean {
    if (attempt >= 6 || remainingMillis <= 1_000L) return false
    return when (error) {
        is WirelessBluetoothConnectException ->
            error.kind == WirelessBluetoothFailureKind.TRANSPORT_CONNECT
        is EOFException,
        is SocketException,
        -> true
        is IOException -> RETRYABLE_SPP_IO_MARKERS.any { marker ->
            error.message.orEmpty().contains(marker, ignoreCase = true)
        }
        else -> false
    }
}

internal fun wirelessCarLifeSppRetryDelayMillis(
    attempt: Int,
    remainingMillis: Long,
): Long {
    require(attempt > 0) { "attempt must be positive" }
    if (remainingMillis <= 0) return 0
    return minOf(attempt * 1_000L, 5_000L, remainingMillis)
}

private fun remainingMillis(deadlineNanos: Long): Long =
    TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
        .coerceAtLeast(0L)

private val RETRYABLE_SPP_IO_MARKERS = listOf(
    "socket closed",
    "connection reset",
    "broken pipe",
    "stream closed",
)

internal fun wifiDirectBootstrapFrequency(): CarLifeWifiFrequency =
    CarLifeWifiFrequency.GHZ_5

internal fun carLifeWifiFrequency(
    frequencyMHz: Int?,
    channel: Int,
): CarLifeWifiFrequency? =
    when {
        frequencyMHz != null && frequencyMHz in 2_400..2_500 ->
            CarLifeWifiFrequency.GHZ_2_4
        frequencyMHz != null && frequencyMHz in 4_900..5_900 ->
            CarLifeWifiFrequency.GHZ_5
        channel in 1..14 -> CarLifeWifiFrequency.GHZ_2_4
        channel in 32..177 -> CarLifeWifiFrequency.GHZ_5
        else -> null
    }

internal fun selectWirelessCarLifeBluetoothCandidate(
    selected: CarLifeWirelessDeviceRecord?,
    pairedDevices: List<WirelessBluetoothDevice>,
): WirelessBluetoothDevice {
    if (selected != null) {
        val configuredAddress = selected.bluetoothAddress
            ?: throw CarLifeConnectionException(
                CarLifeFailureKind.WIRELESS_DEVICE_REQUIRED,
                "The selected phone cannot be used for CarLife Wi-Fi Direct",
            )
        return pairedDevices.firstOrNull {
            it.address.equals(configuredAddress, ignoreCase = true)
        } ?: WirelessBluetoothDevice(
            address = configuredAddress,
            name = selected.name,
            connected = false,
        )
    }
    return pairedDevices.singleOrNull()
        ?: throw CarLifeConnectionException(
            CarLifeFailureKind.WIRELESS_DEVICE_REQUIRED,
            if (pairedDevices.isEmpty()) {
                "No paired phone is available for CarLife Wi-Fi Direct"
            } else {
                "Select a phone before starting CarLife Wi-Fi Direct"
            },
        )
}
