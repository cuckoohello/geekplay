package com.shilapi.xcertplay.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.transport.CarPlayLocationFix
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.NmeaLocationEncoder
import com.shilapi.xcertplay.transport.isUsableCarPlayLocationFix
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground Android location source for iAP2 LocationInformation.
 *
 * Raw GPS NMEA is preferred, followed by usable GPS, fused, and network fixes.
 */
class AndroidCarPlayLocationProvider(
    context: Context,
    private val preferredLocationAgeMillis: Long = DEFAULT_PREFERRED_LOCATION_AGE_MILLIS,
) : Iap2LocationProvider {
    private val applicationContext = context.applicationContext
    private val locationManager =
        applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val stateLock = Any()
    private val preferredProviders = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(LocationManager.FUSED_PROVIDER)
        }
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { it in locationManager.allProviders }
    private val latestFixes = ConcurrentHashMap<String, CarPlayLocationSample>()
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val provider = location.provider ?: return
            if (provider in preferredProviders) {
                cacheLocation(
                    provider = provider,
                    location = location,
                    receivedElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
                )
            }
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
    }

    private var started = false
    private var gpsStatusSubscription: GpsStatusSubscription? = null
    private var reportedSource: String? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean = synchronized(stateLock) {
        if (started) {
            true
        } else {
            val subscription = GpsStatusMonitor.observe(applicationContext) { snapshot ->
                val fix = snapshot.fix
                if (fix == null) {
                    latestFixes.remove(LocationManager.GPS_PROVIDER)
                } else {
                    latestFixes[LocationManager.GPS_PROVIDER] =
                        fix.toCarPlayLocationSample(LocationManager.GPS_PROVIDER)
                }
            }
            gpsStatusSubscription = subscription
            GpsStatusMonitor.currentSnapshot(applicationContext).fix?.let { fix ->
                latestFixes[LocationManager.GPS_PROVIDER] =
                    fix.toCarPlayLocationSample(LocationManager.GPS_PROVIDER)
            }
            seedLastKnownLocations()
            var subscribedProviders = if (subscription.sourceStarted) 1 else 0
            for (provider in preferredProviders) {
                try {
                    locationManager.requestLocationUpdates(
                        provider,
                        UPDATE_INTERVAL_MILLIS,
                        MIN_DISTANCE_METERS,
                        listener,
                        Looper.getMainLooper(),
                    )
                    subscribedProviders++
                } catch (error: Exception) {
                    Log.w(TAG, "Could not subscribe to Android location provider $provider", error)
                }
            }
            started = subscribedProviders > 0
            if (!started) {
                gpsStatusSubscription?.close()
                gpsStatusSubscription = null
                Log.w(TAG, "No Android location provider could be started")
            }
            started
        }
    }

    @SuppressLint("MissingPermission")
    private fun seedLastKnownLocations() {
        for (provider in preferredProviders) {
            val location = try {
                locationManager.getLastKnownLocation(provider)
            } catch (error: Exception) {
                Log.w(TAG, "Could not read last known location from $provider", error)
                null
            } ?: continue
            val receivedElapsedRealtimeMillis = location.elapsedRealtimeNanos
                .takeIf { it > 0L }
                ?.div(NANOS_PER_MILLISECOND)
            if (receivedElapsedRealtimeMillis == null) {
                Log.w(TAG, "Ignored $provider last-known location without monotonic timestamp")
                continue
            }
            cacheLocation(provider, location, receivedElapsedRealtimeMillis)
            Log.i(
                TAG,
                "Seeded $provider location receivedAgeMs=" +
                    (SystemClock.elapsedRealtime() - receivedElapsedRealtimeMillis) +
                    " wallAgeMs=" +
                    (System.currentTimeMillis() - location.time),
            )
        }
    }

    override fun stop() {
        val shouldUnregister = synchronized(stateLock) {
            val wasStarted = started
            started = false
            wasStarted
        }
        if (!shouldUnregister) return
        try {
            locationManager.removeUpdates(listener)
        } catch (_: Exception) {
            // Already unregistered.
        }
        gpsStatusSubscription?.close()
        gpsStatusSubscription = null
        latestFixes.clear()
        reportSource(null)
    }

    override fun latestNmea(): String? {
        val rawNmea = GpsStatusMonitor.rawNmeaSnapshot()
        rawNmea.nmea?.let { nmea ->
            reportSource(RAW_NMEA_SOURCE)
            return nmea
        }
        if (rawNmea.inputActive) {
            reportSource(NO_LOCATION_SOURCE)
            return null
        }
        val sample = latestSample()
        if (sample == null) {
            reportSource(NO_LOCATION_SOURCE)
            return null
        }
        reportSource(sample.provider)
        return try {
            NmeaLocationEncoder.encode(sample.fix)
        } catch (error: Throwable) {
            Log.w(TAG, "Could not encode Android location as NMEA", error)
            null
        }
    }

    private fun latestSample(): CarPlayLocationSample? =
        newestFreshCarPlayLocationSample(
            samples = latestFixes.values.asSequence(),
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            maximumAgeMillis = preferredLocationAgeMillis,
        )

    private fun reportSource(source: String?) {
        val value = source ?: NO_LOCATION_SOURCE
        val changed = synchronized(stateLock) {
            if (reportedSource == value) {
                false
            } else {
                reportedSource = value
                true
            }
        }
        if (changed) Log.i(TAG, "Selected location source=$value")
    }

    private fun cacheLocation(
        provider: String,
        location: Location,
        receivedElapsedRealtimeMillis: Long,
    ) {
        val fix = location.toCarPlayLocationFix()
        if (fix == null) {
            Log.w(
                TAG,
                "Ignored unusable $provider fix wallAgeMs=" +
                    (System.currentTimeMillis() - location.time),
            )
            return
        }
        latestFixes[provider] = CarPlayLocationSample(
            provider = provider,
            fix = fix,
            receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
        )
    }

    private fun Location.toCarPlayLocationFix(): CarPlayLocationFix? {
        val accuracyMeters = accuracy.takeIf { hasAccuracy() }?.toDouble()
        if (!areUsableLocationCoordinates(latitude, longitude) ||
            !isUsableLocationAccuracy(accuracyMeters)
        ) {
            return null
        }
        return CarPlayLocationFix(
            latitudeDegrees = latitude,
            longitudeDegrees = longitude,
            altitudeMeters = altitude.takeIf { hasAltitude() && it.isFinite() },
            bearingDegrees = bearing
                .takeIf { hasBearing() && it.isFinite() }
                ?.toDouble(),
            speedMetersPerSecond = speed
                .takeIf { hasSpeed() && it.isFinite() && it >= 0f }
                ?.toDouble(),
            accuracyMeters = accuracyMeters,
            timestampMillis = time,
        )
    }

    private fun GpsLocationFix.toCarPlayLocationSample(
        provider: String,
    ): CarPlayLocationSample =
        CarPlayLocationSample(
            provider = provider,
            fix = CarPlayLocationFix(
                latitudeDegrees = latitudeDegrees,
                longitudeDegrees = longitudeDegrees,
                altitudeMeters = altitudeMeters,
                bearingDegrees = bearingDegrees,
                speedMetersPerSecond = speedMetersPerSecond,
                accuracyMeters = accuracyMeters,
                timestampMillis = timestampMillis,
            ),
            receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
        )

    companion object {
        private const val TAG = "CarPlayLocation"
        private const val UPDATE_INTERVAL_MILLIS = 1_000L
        private const val MIN_DISTANCE_METERS = 0f
        private const val DEFAULT_PREFERRED_LOCATION_AGE_MILLIS = 30_000L
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private const val RAW_NMEA_SOURCE = "gps-nmea"
        private const val NO_LOCATION_SOURCE = "none"
    }
}

internal data class CarPlayLocationSample(
    val provider: String,
    val fix: CarPlayLocationFix,
    val receivedElapsedRealtimeMillis: Long,
)

internal fun newestFreshCarPlayLocationFix(
    samples: Sequence<CarPlayLocationSample>,
    nowElapsedRealtimeMillis: Long,
    maximumAgeMillis: Long,
): CarPlayLocationFix? =
    newestFreshCarPlayLocationSample(
        samples = samples,
        nowElapsedRealtimeMillis = nowElapsedRealtimeMillis,
        maximumAgeMillis = maximumAgeMillis,
    )?.fix

private fun newestFreshCarPlayLocationSample(
    samples: Sequence<CarPlayLocationSample>,
    nowElapsedRealtimeMillis: Long,
    maximumAgeMillis: Long,
): CarPlayLocationSample? =
    samples
        .filter { sample ->
            nowElapsedRealtimeMillis - sample.receivedElapsedRealtimeMillis in
                0..maximumAgeMillis
        }
        .filter { sample -> isUsableCarPlayLocationFix(sample.fix) }
        .maxWithOrNull(
            compareBy<CarPlayLocationSample> { providerPriority(it.provider) }
                .thenBy { it.receivedElapsedRealtimeMillis },
        )

private fun providerPriority(provider: String): Int = when (provider) {
    LocationManager.GPS_PROVIDER -> 2
    LocationManager.FUSED_PROVIDER -> 1
    else -> 0
}
