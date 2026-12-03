package com.geekplay.location

import android.content.Context
import android.os.SystemClock
import com.geekplay.platform.android.location.AndroidVehicleLocationSource
import com.geekplay.transport.CarPlayLocationFix
import com.geekplay.transport.Iap2LocationProvider
import com.geekplay.transport.NmeaLocationEncoder
import com.geekplay.vehicle.location.VehicleLocationFix
import com.geekplay.vehicle.location.VehicleLocationSource
import java.io.Closeable

interface CarPlayLocationReportingObserver {
    fun onReportingRequested(requested: Boolean)
    fun onLocationSent()
}

/** Adapts the shared Android location source to iAP2 without creating another GPS subscription. */
class AndroidCarPlayLocationProvider(
    context: Context,
    private val preferredLocationAgeMillis: Long = DEFAULT_PREFERRED_LOCATION_AGE_MILLIS,
    private val source: VehicleLocationSource = AndroidVehicleLocationSource(context),
    private val reportingObserver: CarPlayLocationReportingObserver? = null,
) : Iap2LocationProvider {
    private val lock = Any()
    private var subscription: Closeable? = null
    private var generation = 0L
    @Volatile private var fix: VehicleLocationFix? = null

    override fun start(): Boolean = synchronized(lock) {
        if (subscription != null) return true
        val owner = ++generation
        subscription = source.observe { next -> synchronized(lock) { if (owner == generation) fix = next } }
        if (subscription == null) fix = null
        subscription != null
    }

    override fun stop() {
        val handle = synchronized(lock) { subscription.also { generation++; subscription = null; fix = null } }
        handle?.close()
        reportingObserver?.onReportingRequested(false)
    }

    override fun onReportingRequested(requested: Boolean) {
        reportingObserver?.onReportingRequested(requested)
    }

    override fun onLocationSent() {
        reportingObserver?.onLocationSent()
    }

    override fun latestNmea(): String? {
        val current = fix ?: return null
        val age = SystemClock.elapsedRealtime() - current.receivedElapsedRealtimeMillis
        if (age !in 0..preferredLocationAgeMillis) return null
        return NmeaLocationEncoder.encode(CarPlayLocationFix(
            latitudeDegrees = current.latitudeDegrees,
            longitudeDegrees = current.longitudeDegrees,
            altitudeMeters = current.altitudeMeters,
            bearingDegrees = current.bearingDegrees,
            speedMetersPerSecond = current.speedMetersPerSecond,
            accuracyMeters = current.accuracyMeters,
            timestampMillis = current.timestampMillis,
        ))
    }

    companion object {
        private const val DEFAULT_PREFERRED_LOCATION_AGE_MILLIS = 30_000L
    }
}
