package com.geekplay.platform.android.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.geekplay.vehicle.location.VehicleLocationFix
import com.geekplay.vehicle.location.VehicleLocationSource
import java.io.Closeable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Public-API Android location source shared by projection protocols.
 *
 * The source subscribes only while a protocol holds the returned handle. It prefers GPS but also
 * accepts fused/network fixes on platforms that expose them, matching CarPlay's existing fallback.
 */
class AndroidVehicleLocationSource(context: Context) : VehicleLocationSource {
    private val appContext = context.applicationContext

    override fun observe(observer: (VehicleLocationFix) -> Unit): Closeable? {
        if (
            appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED &&
            appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val manager =
            appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { it in manager.allProviders }
        if (providers.isEmpty()) return null

        val closed = AtomicBoolean(false)
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (closed.get()) return
                location.toVehicleLocationFix()?.let(observer)
            }

            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
        }
        var subscriptions = 0
        providers.forEach { provider ->
            try {
                @Suppress("MissingPermission")
                manager.requestLocationUpdates(
                    provider,
                    UPDATE_INTERVAL_MILLIS,
                    MIN_DISTANCE_METERS,
                    listener,
                    Looper.getMainLooper(),
                )
                subscriptions += 1
                @Suppress("MissingPermission")
                manager.getLastKnownLocation(provider)
                    ?.takeIf(::isFreshLastKnownLocation)
                    ?.toVehicleLocationFix()
                    ?.let(observer)
            } catch (error: SecurityException) {
                Log.w(TAG, "Location permission was revoked for $provider", error)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not subscribe to location provider $provider", error)
            }
        }
        if (subscriptions == 0) return null
        return Closeable {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    @Suppress("MissingPermission")
                    manager.removeUpdates(listener)
                }
            }
        }
    }

    internal fun Location.toVehicleLocationFix(): VehicleLocationFix? {
        val accuracy = accuracy.takeIf { hasAccuracy() }?.toDouble()
        if (
            !latitude.isFinite() ||
            !longitude.isFinite() ||
            latitude !in -90.0..90.0 ||
            longitude !in -180.0..180.0 ||
            latitude == 0.0 && longitude == 0.0 ||
            accuracy != null && (!accuracy.isFinite() || accuracy < 0.0)
        ) {
            return null
        }
        return VehicleLocationFix(
            latitudeDegrees = latitude,
            longitudeDegrees = longitude,
            altitudeMeters = altitude.takeIf { hasAltitude() && it.isFinite() },
            bearingDegrees = bearing.takeIf { hasBearing() && it.isFinite() }?.toDouble(),
            speedMetersPerSecond =
                speed.takeIf { hasSpeed() && it.isFinite() && it >= 0f }?.toDouble(),
            accuracyMeters = accuracy,
            timestampMillis = time,
            receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis(),
        )
    }

    internal fun isFreshLastKnownLocation(location: Location): Boolean {
        val ageMillis = System.currentTimeMillis() - location.time
        return ageMillis in 0..MAXIMUM_LAST_KNOWN_AGE_MILLIS
    }

    /**
     * Keep Android's monotonic fix timestamp so a stale last-known location cannot become fresh
     * merely because this source read it now. The wall-clock fallback is for malformed/OEM fixes
     * that omit elapsedRealtimeNanos.
     */
    private fun Location.receivedElapsedRealtimeMillis(): Long {
        val monotonicNanos = elapsedRealtimeNanos
        if (monotonicNanos > 0L) {
            return TimeUnit.NANOSECONDS.toMillis(monotonicNanos)
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        val wallAge = (System.currentTimeMillis() - time).coerceAtLeast(0L)
        return (nowElapsed - wallAge).coerceAtLeast(0L)
    }

    private companion object {
        const val TAG = "VehicleLocation"
        const val UPDATE_INTERVAL_MILLIS = 1_000L
        const val MIN_DISTANCE_METERS = 0f
        const val MAXIMUM_LAST_KNOWN_AGE_MILLIS = 30_000L
    }
}
