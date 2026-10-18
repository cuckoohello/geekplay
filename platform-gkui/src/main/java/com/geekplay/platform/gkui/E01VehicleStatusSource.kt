package com.geekplay.platform.gkui

import android.os.SystemClock
import android.util.Log
import com.geekplay.vehicle.status.VehicleStatusSnapshot
import com.geekplay.vehicle.status.VehicleStatusSource
import com.geekplay.vehicle.status.VehicleStatusSourceFactory
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class E01VehicleStatusReading(
    val status: VehicleStatusSnapshot,
    val capturedElapsedRealtimeMillis: Long,
)

internal object E01VehicleStatusDecoder {
    fun decode(
        responses: Map<Int, ByteArray?>,
        capturedElapsedRealtimeMillis: Long,
    ): E01VehicleStatusReading? {
        val batteryPercent = response(responses, BATTERY_SOC, 4)?.let {
            unsigned16(it, 3).takeIf { raw -> raw <= 1_000 }?.div(10.0)
        }
        val rangeKm = response(responses, ESTIMATED_RANGE, 11)?.let {
            unsigned16(it, 10).takeIf { range -> range <= 3_000 }
        }
        val charging = response(responses, CHARGE_STATE, 22)?.let {
            when (unsigned(it[22])) {
                1 -> true
                2, 7 -> false
                else -> null
            }
        }
        if (batteryPercent == null && rangeKm == null && charging == null) return null

        return E01VehicleStatusReading(
            status = VehicleStatusSnapshot(
                rangeKm = rangeKm,
                batteryPercent = batteryPercent,
                charging = charging,
            ),
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    private fun response(
        responses: Map<Int, ByteArray?>,
        subcode: Int,
        lastRequiredIndex: Int,
    ): ByteArray? = responses[subcode]?.takeIf {
        it.size > lastRequiredIndex && unsigned(it[0]) == subcode
    }

    private fun unsigned16(bytes: ByteArray, offset: Int): Int =
        (unsigned(bytes[offset]) shl 8) or unsigned(bytes[offset + 1])

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    private const val BATTERY_SOC = 25
    private const val ESTIMATED_RANGE = 7
    private const val CHARGE_STATE = 3
}

internal fun E01VehicleStatusReading.freshSnapshot(
    nowElapsedRealtimeMillis: Long,
    staleAfterMillis: Long,
): VehicleStatusSnapshot? {
    require(staleAfterMillis >= 0) { "staleAfterMillis must not be negative" }
    val age = nowElapsedRealtimeMillis - capturedElapsedRealtimeMillis
    return status.takeIf { age in 0..staleAfterMillis }
}

object E01VehicleStatusSourceFactory : VehicleStatusSourceFactory {
    override fun create(): VehicleStatusSource = E01VehicleStatusSource()
}

/**
 * Polls only the GE13 values represented by the shared vehicle-status domain.
 */
internal class E01VehicleStatusSource(
    private val rpc: E01RpcTransport = E01RpcClient(::logDiagnostic),
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : VehicleStatusSource {
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "geekplay-e01-vehicle-status").apply { isDaemon = true }
    }
    private val pollLock = Any()

    @Volatile private var started = false
    @Volatile private var closed = false
    @Volatile private var latest: E01VehicleStatusReading? = null
    private var lastAvailability: String? = null

    @Synchronized
    override fun start() {
        if (started || closed) return
        started = true
        worker.scheduleWithFixedDelay(
            ::pollSafely,
            0,
            POLL_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    override fun snapshot(): VehicleStatusSnapshot? {
        if (closed) return null
        var reading = freshReading()
        if (reading == null && started && !closed) {
            synchronized(pollLock) {
                reading = freshReading() ?: readStatus().also { decoded ->
                    if (decoded != null) latest = decoded
                }
            }
        }
        return reading?.freshSnapshot(
            nowElapsedRealtimeMillis = elapsedRealtime(),
            staleAfterMillis = STALE_AFTER_MILLIS,
        )
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        worker.shutdownNow()
        synchronized(pollLock) {
            latest = null
        }
    }

    private fun pollSafely() {
        if (closed) return
        try {
            synchronized(pollLock) {
                if (closed) return
                readStatus()?.let { latest = it }
                reportAvailability(freshReading())
            }
        } catch (error: Throwable) {
            if (error is Error) throw error
            logDiagnostic("E01 vehicle status poll failed: ${error.javaClass.simpleName}")
        }
    }

    private fun readStatus(): E01VehicleStatusReading? =
        E01VehicleStatusDecoder.decode(
            responses = STATUS_SUBCODES.associateWith(::readCanData),
            capturedElapsedRealtimeMillis = elapsedRealtime(),
        )

    private fun readCanData(subcode: Int): ByteArray? {
        val request = ByteArray(RPC_DATA_LENGTH)
        request[0] = subcode.toByte()
        return rpc.getMessage(GET_CAN_DATA_OPCODE, request)
    }

    private fun freshReading(): E01VehicleStatusReading? =
        latest?.takeIf {
            it.freshSnapshot(
                nowElapsedRealtimeMillis = elapsedRealtime(),
                staleAfterMillis = STALE_AFTER_MILLIS,
            ) != null
        }

    private fun reportAvailability(reading: E01VehicleStatusReading?) {
        val status = reading?.status
        val availability =
            "range=${status?.rangeKm != null} " +
                "soc=${status?.batteryPercent != null} " +
                "charging=${status?.charging != null}"
        if (availability == lastAvailability) return
        lastAvailability = availability
        logDiagnostic("E01 vehicle status $availability")
    }

    internal companion object {
        const val GET_CAN_DATA_OPCODE = 1881
        const val RPC_DATA_LENGTH = 25
        const val POLL_INTERVAL_MILLIS = 10_000L
        const val STALE_AFTER_MILLIS = 90_000L
        val STATUS_SUBCODES = listOf(3, 7, 25)

        private const val TAG = "E01VehicleStatus"

        private fun logDiagnostic(message: String) {
            Log.i(TAG, message)
        }
    }
}
