package com.shilapi.xcertplay.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.transport.CarPlayLocationFix
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.NmeaLocationEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground Android location source for iAP2 LocationInformation.
 *
 * The freshest usable fix from GPS, fused, or network location is sent.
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
    private val latestFixes = ConcurrentHashMap<String, CarPlayLocationFix>()
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val provider = location.provider ?: return
            if (provider in preferredProviders) {
                latestFixes[provider] = location.toCarPlayLocationFix()
            }
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
    }

    private var started = false
    private var gpsStatusSubscription: GpsStatusSubscription? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean = synchronized(stateLock) {
        if (started) {
            true
        } else {
            val subscription = GpsStatusMonitor.observe(applicationContext) { snapshot ->
                snapshot.fix?.let { fix ->
                    latestFixes[LocationManager.GPS_PROVIDER] = fix.toCarPlayLocationFix()
                }
            }
            gpsStatusSubscription = subscription
            GpsStatusMonitor.currentSnapshot(applicationContext).fix?.let { fix ->
                latestFixes[LocationManager.GPS_PROVIDER] = fix.toCarPlayLocationFix()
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
            latestFixes[provider] = location.toCarPlayLocationFix()
            Log.i(
                TAG,
                "Seeded $provider location ageMs=${(System.currentTimeMillis() - location.time).coerceAtLeast(0)}",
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
    }

    override fun latestNmea(): String? {
        val fix = latestFix() ?: return null
        return try {
            NmeaLocationEncoder.encode(fix)
        } catch (error: Throwable) {
            Log.w(TAG, "Could not encode Android location as NMEA", error)
            null
        }
    }

    private fun latestFix(): CarPlayLocationFix? {
        val now = System.currentTimeMillis()
        return newestFreshCarPlayLocationFix(
            fixes = preferredProviders.asSequence()
                .plus(LocationManager.GPS_PROVIDER)
                .mapNotNull(latestFixes::get),
            nowMillis = now,
            maximumAgeMillis = preferredLocationAgeMillis,
        )
    }

    private fun Location.toCarPlayLocationFix(): CarPlayLocationFix =
        CarPlayLocationFix(
            latitudeDegrees = latitude,
            longitudeDegrees = longitude,
            altitudeMeters = altitude.takeIf { hasAltitude() },
            bearingDegrees = bearing.takeIf { hasBearing() }?.toDouble(),
            speedMetersPerSecond = speed.takeIf { hasSpeed() }?.toDouble(),
            accuracyMeters = accuracy.takeIf { hasAccuracy() }?.toDouble(),
            timestampMillis = time,
        )

    private fun GpsLocationFix.toCarPlayLocationFix(): CarPlayLocationFix =
        CarPlayLocationFix(
            latitudeDegrees = latitudeDegrees,
            longitudeDegrees = longitudeDegrees,
            altitudeMeters = altitudeMeters,
            bearingDegrees = bearingDegrees,
            speedMetersPerSecond = speedMetersPerSecond,
            accuracyMeters = accuracyMeters,
            timestampMillis = timestampMillis,
        )

    companion object {
        private const val TAG = "CarPlayLocation"
        private const val UPDATE_INTERVAL_MILLIS = 1_000L
        private const val MIN_DISTANCE_METERS = 0f
        private const val DEFAULT_PREFERRED_LOCATION_AGE_MILLIS = 30_000L
    }
}

internal fun newestFreshCarPlayLocationFix(
    fixes: Sequence<CarPlayLocationFix>,
    nowMillis: Long,
    maximumAgeMillis: Long,
): CarPlayLocationFix? =
    fixes
        .mapNotNull { fix ->
            fix.timestampMillis?.let { timestampMillis -> fix to timestampMillis }
        }
        .filter { (_, timestampMillis) ->
            nowMillis - timestampMillis <= maximumAgeMillis
        }
        .maxByOrNull { (_, timestampMillis) -> timestampMillis }
        ?.first
