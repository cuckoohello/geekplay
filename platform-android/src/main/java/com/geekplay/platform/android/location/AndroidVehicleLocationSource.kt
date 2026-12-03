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
import com.geekplay.vehicle.location.VehicleLocationProvider
import java.io.Closeable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class AndroidLocationAvailability { PERMISSION_REQUIRED, LOCATION_DISABLED, UNAVAILABLE, AVAILABLE }

data class AndroidLocationSnapshot(
    val availability: AndroidLocationAvailability,
    val fix: VehicleLocationFix?,
    val hasPrecisePermission: Boolean,
)

/**
 * Public-API Android location source shared by projection protocols.
 *
 * The source subscribes only while a protocol holds the returned handle. It prefers GPS but also
 * accepts fused/network fixes on platforms that expose them, matching CarPlay's existing fallback.
 */
class AndroidVehicleLocationSource(context: Context) : VehicleLocationSource {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val lock = Any()
    private val observers = linkedMapOf<AtomicBoolean, (VehicleLocationFix) -> Unit>()
    private var latestFix: VehicleLocationFix? = null
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val fix = location.toVehicleLocationFix() ?: return
            val subscribers = synchronized(lock) {
                if (observers.isEmpty()) return
                if (latestFix?.receivedElapsedRealtimeMillis?.let { it > fix.receivedElapsedRealtimeMillis } == true) return
                latestFix = fix
                observers.toList()
            }
            subscribers.forEach { (closed, observer) -> if (!closed.get()) observer(fix) }
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
        override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
    }

    fun snapshot(): AndroidLocationSnapshot {
        val precise = appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val availability = when {
            !precise && !coarse -> AndroidLocationAvailability.PERMISSION_REQUIRED
            manager == null -> AndroidLocationAvailability.UNAVAILABLE
            else -> try {
                when {
                    providers(manager).isEmpty() -> AndroidLocationAvailability.UNAVAILABLE
                    providers(manager).none { manager.isProviderEnabled(it) } -> AndroidLocationAvailability.LOCATION_DISABLED
                    else -> AndroidLocationAvailability.AVAILABLE
                }
            } catch (_: RuntimeException) {
                AndroidLocationAvailability.UNAVAILABLE
            }
        }
        return AndroidLocationSnapshot(availability, synchronized(lock) { latestFix }, precise)
    }

    override fun observe(observer: (VehicleLocationFix) -> Unit): Closeable? {
        if (
            appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED &&
            appContext.checkCallingOrSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val manager = manager ?: return null
        val providers = providers(manager)
        if (providers.isEmpty()) return null
        val closed = AtomicBoolean(false)
        val cached = synchronized(lock) {
            if (observers.isEmpty()) {
                var subscriptions = 0
                providers.forEach { provider ->
                    try {
                        @Suppress("MissingPermission")
                        manager.requestLocationUpdates(provider, UPDATE_INTERVAL_MILLIS, MIN_DISTANCE_METERS, listener, Looper.getMainLooper())
                        subscriptions += 1
                        @Suppress("MissingPermission")
                        val fix = manager.getLastKnownLocation(provider)?.takeIf(::isFreshLastKnownLocation)?.toVehicleLocationFix()
                        if (fix != null && (latestFix == null || fix.receivedElapsedRealtimeMillis >= latestFix!!.receivedElapsedRealtimeMillis)) latestFix = fix
                    } catch (error: SecurityException) {
                        Log.w(TAG, "Location permission was revoked for $provider", error)
                    } catch (error: RuntimeException) {
                        Log.w(TAG, "Could not subscribe to location provider $provider", error)
                    }
                }
                if (subscriptions == 0) return null
            }
            observers[closed] = observer
            latestFix?.takeIf { SystemClock.elapsedRealtime() - it.receivedElapsedRealtimeMillis in 0..MAXIMUM_LAST_KNOWN_AGE_MILLIS }
        }
        cached?.let(observer)
        return Closeable {
            if (closed.compareAndSet(false, true)) {
                synchronized(lock) {
                    observers.remove(closed)
                    if (observers.isEmpty()) runCatching {
                        @Suppress("MissingPermission")
                        manager.removeUpdates(listener)
                    }
                }
            }
        }
    }

    private fun providers(manager: LocationManager): List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { it in manager.allProviders }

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
            provider = when (provider) {
                LocationManager.GPS_PROVIDER -> VehicleLocationProvider.GPS
                LocationManager.NETWORK_PROVIDER -> VehicleLocationProvider.NETWORK
                "fused" -> VehicleLocationProvider.FUSED
                else -> VehicleLocationProvider.UNKNOWN
            },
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
