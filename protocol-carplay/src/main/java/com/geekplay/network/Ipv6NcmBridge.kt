package com.geekplay.network

import android.os.ParcelFileDescriptor
import android.util.Log
import com.geekplay.transport.EthernetIpv6Codec
import com.geekplay.transport.NcmUsbBridge
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

internal interface Ipv6NcmTransport : Closeable {
    fun recv(timeoutMillis: Long): ByteArray?
    fun send(frame: ByteArray, timeoutMillis: Int)
}

private class UsbIpv6NcmTransport(private val ncm: NcmUsbBridge) : Ipv6NcmTransport {
    override fun recv(timeoutMillis: Long) = ncm.recv(timeoutMillis)
    override fun send(frame: ByteArray, timeoutMillis: Int) = ncm.send(frame, timeoutMillis)
    override fun close() = ncm.close()
}

internal interface Ipv6Tun : Closeable {
    fun input(): InputStream
    fun output(): OutputStream
}

private class DescriptorIpv6Tun(private val tun: ParcelFileDescriptor) : Ipv6Tun {
    override fun input(): InputStream = FileInputStream(tun.fileDescriptor)
    override fun output(): OutputStream = FileOutputStream(tun.fileDescriptor)
    override fun close() = tun.close()
}

/**
 * Moves IPv6 packets between an Android VpnService tun and the iPhone NCM Ethernet link.
 *
 * NCM carries Ethernet frames while the tun is a layer-3 device, so this bridge strips and
 * restores the Ethernet II header. Link-local neighbor discovery stays in the Android kernel,
 * mirroring LIVI's reliance on the host kernel for NDP on its TAP interface.
 */
class Ipv6NcmBridge internal constructor(
    private val ncm: Ipv6NcmTransport,
    private val tun: Ipv6Tun,
    private val hostMac: ByteArray,
    private val onError: (Throwable) -> Unit,
) : Closeable {
    constructor(
        ncm: NcmUsbBridge,
        tun: ParcelFileDescriptor,
        hostMac: ByteArray,
        onError: (Throwable) -> Unit,
    ) : this(UsbIpv6NcmTransport(ncm), DescriptorIpv6Tun(tun), hostMac, onError)

    init {
        require(hostMac.size == EthernetIpv6Codec.MAC_BYTES) { "hostMac must be 6 bytes" }
    }

    @Volatile
    private var peerMac: ByteArray? = null
    private var loggedInbound = false
    private var loggedOutbound = false
    private var loggedWaitingForPeer = false
    private val lifecycleLock = Any()
    private var closed = false
    private val running = AtomicBoolean(false)
    private var ncmToTunThread: Thread? = null
    private var tunToNcmThread: Thread? = null

    fun start() {
        synchronized(lifecycleLock) {
            check(!closed) { "bridge is closed" }
            check(running.compareAndSet(false, true)) { "bridge is already started" }
            val inputPump = Thread(::runNcmToTun, "ncm-ipv6-in").apply { isDaemon = true }
            val outputPump = Thread(::runTunToNcm, "ncm-ipv6-out").apply { isDaemon = true }
            ncmToTunThread = inputPump
            tunToNcmThread = outputPump
            inputPump.start()
            outputPump.start()
        }
    }

    override fun close() {
        val pumps = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            running.set(false)
            ncmToTunThread to tunToNcmThread
        }
        var failure: Exception? = null
        try {
            tun.close()
        } catch (error: Exception) {
            failure = error
        }
        join(pumps.second, "out")
        try {
            ncm.close()
        } catch (error: Exception) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        } finally {
            join(pumps.first, "in")
        }
        failure?.let { throw it }
    }

    private fun runNcmToTun() {
        try {
            if (!running.get()) return
            val output = tun.output()
            while (running.get()) {
                val frame = ncm.recv(READ_TIMEOUT_MILLIS)
                if (!running.get()) return
                if (frame == null) continue
                val ipv6 = EthernetIpv6Codec.parseIpv6View(frame) ?: continue
                if (!ipv6.sourceMacEquals(peerMac)) {
                    peerMac = ipv6.copySourceMac()
                }
                if (!loggedInbound) {
                    loggedInbound = true
                    Log.i(
                        TAG,
                        "ncm first inbound ipv6 bytes=${ipv6.payloadLength} " +
                            "peer=${checkNotNull(peerMac).macString()}",
                    )
                }
                output.write(frame, ipv6.payloadOffset, ipv6.payloadLength)
            }
        } catch (error: IOException) {
            if (running.get()) onError(error)
        } catch (error: RuntimeException) {
            if (running.get()) onError(error)
        }
    }

    private fun runTunToNcm() {
        try {
            if (!running.get()) return
            val input = tun.input()
            val buffer = ByteArray(TUN_READ_BYTES)
            while (running.get()) {
                val length = input.read(buffer)
                if (!running.get()) return
                if (length == -1) {
                    if (running.get()) onError(IOException("NCM IPv6 tunnel closed"))
                    return
                }
                // Android's TUN fd may transiently report a zero-byte read while its network is
                // being registered. It is neither EOF (-1) nor an IPv6 packet.
                if (length == 0) {
                    LockSupport.parkNanos(ZERO_READ_BACKOFF_NANOS)
                    continue
                }
                val tunPacket = buffer.copyOf(length)
                val ipv6 = EthernetIpv6Codec.addNeighborAdvertisementTargetMac(tunPacket, hostMac)
                if (ipv6.size != tunPacket.size) {
                    Log.i(TAG, "ncm added target-link-layer option to neighbor advertisement")
                }
                val multicastMac = EthernetIpv6Codec.multicastDestinationMac(ipv6)
                val mac = multicastMac ?: peerMac
                if (mac == null) {
                    if (!loggedWaitingForPeer) {
                        loggedWaitingForPeer = true
                        Log.i(TAG, "ncm deferred outbound unicast bytes=$length until peer MAC is learned")
                    }
                    continue
                }
                if (!loggedOutbound) {
                    loggedOutbound = true
                    Log.i(
                        TAG,
                        "ncm first outbound ipv6 bytes=$length destination=${mac.macString()} multicast=${multicastMac != null}",
                    )
                }
                val frame = EthernetIpv6Codec.build(hostMac, mac, ipv6)
                ncm.send(frame, WRITE_TIMEOUT_MILLIS)
            }
        } catch (error: IOException) {
            if (running.get()) onError(error)
        } catch (error: RuntimeException) {
            if (running.get()) onError(error)
        }
    }

    private fun join(thread: Thread?, direction: String) {
        if (thread == null || thread === Thread.currentThread()) return
        try {
            thread.join(JOIN_TIMEOUT_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (thread.isAlive) {
            thread.interrupt()
            Log.w(TAG, "ncm pump exit pending direction=$direction waitMs=$JOIN_TIMEOUT_MILLIS")
        }
    }

    private fun ByteArray.macString(): String =
        joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private companion object {
        const val TAG = "geekplay-usb"
        const val READ_TIMEOUT_MILLIS = 1_000L
        const val WRITE_TIMEOUT_MILLIS = 2_000
        const val TUN_READ_BYTES = 4_096
        const val ZERO_READ_BACKOFF_NANOS = 1_000_000L
        const val JOIN_TIMEOUT_MILLIS = 2_000L
    }
}
