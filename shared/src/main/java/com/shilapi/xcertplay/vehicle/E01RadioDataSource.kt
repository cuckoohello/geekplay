package com.shilapi.xcertplay.vehicle

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel

/**
 * Read-only Binder view of the GE13 radio service.
 *
 * Binding deliberately omits BIND_AUTO_CREATE so collecting telemetry cannot start the tuner.
 * Only transactions 12-16 and 20 are reachable from this class.
 */
internal class E01RadioDataSource(
    context: Context,
    private val onDiagnostic: (String) -> Unit = {},
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile private var binder: IBinder? = null
    private var bound = false
    private var catalog: RadioCatalog? = null
    private var catalogReadElapsedRealtimeMillis = Long.MIN_VALUE
    private var lastFailure: String? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val descriptor = runCatching { service.interfaceDescriptor }.getOrNull()
            if (descriptor != DESCRIPTOR) {
                reportFailure("RadioService descriptor mismatch: ${descriptor ?: "unavailable"}")
                return
            }
            binder = service
            clearFailure()
            onDiagnostic("RadioService read-only binding connected")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            binder = null
            reportFailure("RadioService disconnected")
        }
    }

    @Synchronized
    fun start() {
        if (bound) return
        val intent = Intent(ACTION_RADIO_SERVICE).setComponent(
            ComponentName(RADIO_PACKAGE, RADIO_SERVICE_CLASS),
        )
        bound = try {
            appContext.bindService(intent, connection, 0)
        } catch (error: Throwable) {
            reportFailure("RadioService bind unavailable: ${error.javaClass.simpleName}")
            false
        }
        if (!bound) reportFailure("RadioService is not running or cannot be bound")
    }

    fun snapshot(
        capturedElapsedRealtimeMillis: Long,
        refreshCatalog: Boolean,
    ): E01RadioSnapshot? = synchronized(lock) {
        val service = liveBinder() ?: return@synchronized null
        val band = readInt(service, TRANSACTION_GET_BAND)
        val frequency = readInt(service, TRANSACTION_GET_FREQUENCY)
        val status = readInt(service, TRANSACTION_GET_STATUS)

        if (
            refreshCatalog ||
            catalog == null ||
            capturedElapsedRealtimeMillis - catalogReadElapsedRealtimeMillis >= CATALOG_REFRESH_MILLIS
        ) {
            catalog = RadioCatalog(
                named = readStationList(service, TRANSACTION_GET_NAMED_STATIONS),
                scanned = readStationList(service, TRANSACTION_GET_SCANNED_STATIONS),
                favorites = readStationList(service, TRANSACTION_GET_FAVORITE_STATIONS),
            )
            catalogReadElapsedRealtimeMillis = capturedElapsedRealtimeMillis
        }
        val currentCatalog = catalog
        if (band == null && frequency == null && status == null && currentCatalog == null) {
            return@synchronized null
        }
        clearFailure()
        E01RadioDataDecoder.snapshot(
            bandId = band,
            frequencyKhz = frequency,
            status = status,
            namedStations = currentCatalog?.named,
            scannedStations = currentCatalog?.scanned,
            favoriteStations = currentCatalog?.favorites,
            capturedElapsedRealtimeMillis = capturedElapsedRealtimeMillis,
        )
    }

    @Synchronized
    override fun close() {
        binder = null
        catalog = null
        if (!bound) return
        bound = false
        runCatching { appContext.unbindService(connection) }
    }

    private fun liveBinder(): IBinder? {
        val service = binder
        if (service?.isBinderAlive == true) return service
        binder = null
        reportFailure("RadioService read-only binding is unavailable")
        return null
    }

    private fun readInt(service: IBinder, transaction: Int): Int? =
        transact(service, transaction) { reply -> reply.readInt() }

    private fun readStationList(
        service: IBinder,
        transaction: Int,
    ): List<E01RadioStation>? = transact(service, transaction) { reply ->
        val count = reply.readInt()
        if (count < 0) return@transact null
        require(count <= MAX_STATIONS) { "RadioService returned too many stations: $count" }
        buildList {
            repeat(count) {
                if (reply.readInt() != 0) {
                    val frequency = reply.readInt()
                    val band = reply.readInt()
                    val name = reply.readString()
                    val favorite = reply.readInt() == 1
                    E01RadioDataDecoder.station(frequency, band, name, favorite)?.let(::add)
                }
            }
        }
    }

    private fun <T> transact(
        service: IBinder,
        transaction: Int,
        read: (Parcel) -> T,
    ): T? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            if (!service.transact(transaction, data, reply, 0)) {
                reportFailure("RadioService rejected read transaction $transaction")
                null
            } else {
                reply.readException()
                read(reply)
            }
        } catch (error: Throwable) {
            binder = null
            reportFailure(
                "RadioService read transaction $transaction failed: ${error.javaClass.simpleName}",
            )
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun reportFailure(message: String) {
        if (lastFailure != message) {
            lastFailure = message
            onDiagnostic(message)
        }
    }

    private fun clearFailure() {
        lastFailure = null
    }

    private data class RadioCatalog(
        val named: List<E01RadioStation>?,
        val scanned: List<E01RadioStation>?,
        val favorites: List<E01RadioStation>?,
    )

    private companion object {
        const val RADIO_PACKAGE = "com.ecarx.radio.service"
        const val RADIO_SERVICE_CLASS = "com.ecarx.radio.service.RadioService"
        const val ACTION_RADIO_SERVICE = "android.intent.action.START_XCRADIO_SERVICE"
        const val DESCRIPTOR = "com.ecarx.radio.service.IRadioSvc"

        const val TRANSACTION_GET_BAND = 12
        const val TRANSACTION_GET_FREQUENCY = 13
        const val TRANSACTION_GET_SCANNED_STATIONS = 14
        const val TRANSACTION_GET_FAVORITE_STATIONS = 15
        const val TRANSACTION_GET_NAMED_STATIONS = 16
        const val TRANSACTION_GET_STATUS = 20

        const val CATALOG_REFRESH_MILLIS = 60_000L
        const val MAX_STATIONS = 1_024
    }
}
