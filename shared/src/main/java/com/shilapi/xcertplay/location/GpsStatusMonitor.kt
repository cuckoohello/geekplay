package com.shilapi.xcertplay.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GpsStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class GpsStatusState {
    PERMISSION_REQUIRED,
    PROVIDER_DISABLED,
    SEARCHING,
    FIXED,
    UNAVAILABLE,
}

data class GpsLocationFix(
    val latitudeDegrees: Double,
    val longitudeDegrees: Double,
    val altitudeMeters: Double?,
    val bearingDegrees: Double?,
    val speedMetersPerSecond: Double?,
    val accuracyMeters: Double?,
    val timestampMillis: Long,
    val receivedElapsedRealtimeMillis: Long,
) {
    companion object {
        fun from(
            location: Location,
            receivedElapsedRealtimeMillis: Long,
        ): GpsLocationFix? {
            val latitudeDegrees = location.latitude
            val longitudeDegrees = location.longitude
            val accuracyMeters = location.accuracy
                .takeIf { location.hasAccuracy() }
                ?.toDouble()
            if (!areUsableLocationCoordinates(latitudeDegrees, longitudeDegrees) ||
                !isUsableLocationAccuracy(accuracyMeters)
            ) {
                return null
            }
            return GpsLocationFix(
                latitudeDegrees = latitudeDegrees,
                longitudeDegrees = longitudeDegrees,
                altitudeMeters = location.altitude
                    .takeIf { location.hasAltitude() && it.isFinite() },
                bearingDegrees = location.bearing
                    .takeIf { location.hasBearing() && it.isFinite() }
                    ?.toDouble(),
                speedMetersPerSecond = location.speed
                    .takeIf { location.hasSpeed() && it.isFinite() && it >= 0f }
                    ?.toDouble(),
                accuracyMeters = accuracyMeters,
                timestampMillis = location.time,
                receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
            )
        }
    }
}

data class GpsStatusSnapshot(
    val state: GpsStatusState,
    val visibleSatelliteCount: Int = 0,
    val satellitesUsedInFix: Int = 0,
    val fix: GpsLocationFix? = null,
)

internal data class RawNmeaSnapshot(
    val nmea: String?,
    val inputActive: Boolean,
)

object GpsStatusFormatter {
    fun coordinates(snapshot: GpsStatusSnapshot): String? = snapshot.fix
        ?.takeIf { snapshot.state == GpsStatusState.FIXED }
        ?.let {
            String.format(
                Locale.US,
                "%.6f, %.6f",
                it.latitudeDegrees,
                it.longitudeDegrees,
            )
        }
}

class GpsStatusSubscription internal constructor(
    private val cancel: () -> Unit,
    val sourceStarted: Boolean,
) : AutoCloseable {
    private val closed = AtomicBoolean()

    override fun close() {
        if (closed.compareAndSet(false, true)) cancel()
    }
}

/**
 * Process-wide GPS receiver monitor shared by the settings UI and iAP2 location provider.
 *
 * The monitor intentionally accepts fixes from GPS_PROVIDER only. It does not expose network or
 * fused fixes as GPS status, while the CarPlay location provider remains free to use those sources
 * for its own fallback behavior.
 */
object GpsStatusMonitor {
    private const val TAG = "GpsStatusMonitor"
    private const val UPDATE_INTERVAL_MILLIS = 1_000L
    private const val MIN_DISTANCE_METERS = 0f
    private const val FRESH_FIX_AGE_MILLIS = 30_000L
    private const val FRESH_RAW_NMEA_AGE_MILLIS = 3_000L

    private val stateLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val observers = LinkedHashMap<Long, (GpsStatusSnapshot) -> Unit>()
    private var nextObserverId = 0L
    private var applicationContext: Context? = null
    private var locationManager: LocationManager? = null
    private var locationUpdatesRegistered = false
    private var satelliteStatusMonitor: AutoCloseable? = null
    private var rawNmeaMonitor: AutoCloseable? = null
    private var monitoring = false
    private var sourceFailure = false
    private var latestFix: GpsLocationFix? = null
    private val rawNmeaFixCache = NmeaFixCache()
    private var visibleSatelliteCount = 0
    private var satellitesUsedInFix = 0

    private val fixExpiry = Runnable {
        synchronized(stateLock) {
            if (!monitoring) return@synchronized
            publishLocked()
            scheduleFixExpiryLocked()
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (location.provider != LocationManager.GPS_PROVIDER) return
            val receivedElapsedRealtimeMillis = SystemClock.elapsedRealtime()
            val fix = GpsLocationFix.from(location, receivedElapsedRealtimeMillis)
            if (fix == null) {
                Log.w(
                    TAG,
                    "Ignored unusable GPS fix wallAgeMs=" +
                        (System.currentTimeMillis() - location.time),
                )
                return
            }
            synchronized(stateLock) {
                latestFix = fix
                sourceFailure = false
                publishLocked()
                scheduleFixExpiryLocked()
            }
        }

        override fun onProviderEnabled(provider: String) {
            if (provider != LocationManager.GPS_PROVIDER) return
            synchronized(stateLock) {
                sourceFailure = false
                publishLocked()
            }
        }

        override fun onProviderDisabled(provider: String) {
            if (provider != LocationManager.GPS_PROVIDER) return
            synchronized(stateLock) {
                latestFix = null
                rawNmeaFixCache.clear()
                visibleSatelliteCount = 0
                satellitesUsedInFix = 0
                publishLocked()
            }
        }

        override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
    }

    fun observe(
        context: Context,
        observer: (GpsStatusSnapshot) -> Unit,
    ): GpsStatusSubscription {
        val observerId: Long
        val sourceStarted: Boolean
        synchronized(stateLock) {
            initializeLocked(context)
            observerId = nextObserverId++
            observers[observerId] = observer
            sourceStarted = ensureMonitoringLocked()
            publishLocked()
        }
        return GpsStatusSubscription(
            cancel = { removeObserver(observerId) },
            sourceStarted = sourceStarted,
        )
    }

    /** Re-evaluates permission/provider availability after the user returns from system settings. */
    fun refresh(context: Context) {
        synchronized(stateLock) {
            initializeLocked(context)
            if (observers.isEmpty()) return
            ensureMonitoringLocked()
            publishLocked()
        }
    }

    fun currentSnapshot(context: Context): GpsStatusSnapshot = synchronized(stateLock) {
        initializeLocked(context)
        snapshotLocked()
    }

    internal fun rawNmeaSnapshot(): RawNmeaSnapshot = synchronized(stateLock) {
        val nowElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        RawNmeaSnapshot(
            nmea = rawNmeaFixCache.latestFix(
                nowElapsedRealtimeMillis = nowElapsedRealtimeMillis,
                maximumAgeMillis = FRESH_RAW_NMEA_AGE_MILLIS,
            )?.nmea,
            inputActive = rawNmeaFixCache.hasRecentInput(
                nowElapsedRealtimeMillis = nowElapsedRealtimeMillis,
                maximumAgeMillis = FRESH_RAW_NMEA_AGE_MILLIS,
            ),
        )
    }

    private fun removeObserver(observerId: Long) {
        synchronized(stateLock) {
            observers.remove(observerId)
            if (observers.isEmpty()) stopMonitoringLocked()
        }
    }

    private fun initializeLocked(context: Context) {
        if (applicationContext != null) return
        applicationContext = context.applicationContext
        locationManager = applicationContext?.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
    }

    @SuppressLint("MissingPermission")
    private fun ensureMonitoringLocked(): Boolean {
        val basicUnavailableState = basicUnavailableStateLocked()
        if (basicUnavailableState != null) {
            if (monitoring) stopMonitoringLocked()
            return false
        }
        if (monitoring) return true

        val manager = locationManager ?: return false
        sourceFailure = false
        try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                UPDATE_INTERVAL_MILLIS,
                MIN_DISTANCE_METERS,
                locationListener,
                Looper.getMainLooper(),
            )
            locationUpdatesRegistered = true
            monitoring = true
            scheduleSatelliteStatusMonitorLocked(manager)
            scheduleRawNmeaMonitorLocked(manager)
            seedLastKnownGpsFixLocked(manager)
            scheduleFixExpiryLocked()
            return true
        } catch (error: Exception) {
            sourceFailure = true
            Log.w(TAG, "Could not subscribe to GPS updates", error)
            stopMonitoringLocked()
            return false
        }
    }

    @SuppressLint("MissingPermission")
    private fun seedLastKnownGpsFixLocked(manager: LocationManager) {
        val location = try {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (error: Exception) {
            Log.w(TAG, "Could not read last known GPS location", error)
            null
        } ?: return
        val elapsedRealtimeMillis = location.elapsedRealtimeNanos
            .takeIf { it > 0L }
            ?.div(NANOS_PER_MILLISECOND)
            ?: return
        val fix = GpsLocationFix.from(location, elapsedRealtimeMillis) ?: return
        if (isFreshGpsLocationFix(
                fix = fix,
                nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
                maximumAgeMillis = FRESH_FIX_AGE_MILLIS,
            )
        ) {
            latestFix = fix
        }
    }

    private fun scheduleSatelliteStatusMonitorLocked(manager: LocationManager) {
        mainHandler.post {
            synchronized(stateLock) {
                if (!monitoring || satelliteStatusMonitor != null) return@post
                satelliteStatusMonitor = createSatelliteStatusMonitor(manager)
            }
        }
    }

    private fun createSatelliteStatusMonitor(manager: LocationManager): AutoCloseable? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                GnssStatusMonitorApi24(manager, mainHandler, ::onSatelliteEvent).also { it.start() }
            } else {
                LegacyGpsStatusMonitor(manager, ::onSatelliteEvent).also { it.start() }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not subscribe to GPS satellite status", error)
            null
        }

    private fun scheduleRawNmeaMonitorLocked(manager: LocationManager) {
        mainHandler.post {
            synchronized(stateLock) {
                if (!monitoring || rawNmeaMonitor != null) return@post
                rawNmeaMonitor = createRawNmeaMonitor(manager)
            }
        }
    }

    private fun createRawNmeaMonitor(manager: LocationManager): AutoCloseable? =
        try {
            LegacyGpsNmeaMonitor(manager, ::onNmeaReceived).also { it.start() }
        } catch (error: Exception) {
            Log.w(TAG, "Could not subscribe to raw GPS NMEA", error)
            null
        }

    private fun onNmeaReceived(timestampMillis: Long, nmea: String) {
        val receivedElapsedRealtimeMillis = SystemClock.elapsedRealtime()
        synchronized(stateLock) {
            var accepted = false
            for (sentence in nmea.lineSequence()) {
                accepted = rawNmeaFixCache.add(
                    value = sentence,
                    receivedElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
                ) || accepted
            }
            if (!accepted) return
            val rawFix = rawNmeaFixCache.latestFix(
                nowElapsedRealtimeMillis = receivedElapsedRealtimeMillis,
                maximumAgeMillis = FRESH_RAW_NMEA_AGE_MILLIS,
            ) ?: return
            latestFix = GpsLocationFix(
                latitudeDegrees = rawFix.latitudeDegrees,
                longitudeDegrees = rawFix.longitudeDegrees,
                altitudeMeters = rawFix.altitudeMeters,
                bearingDegrees = rawFix.bearingDegrees,
                speedMetersPerSecond = rawFix.speedMetersPerSecond,
                accuracyMeters = null,
                timestampMillis = timestampMillis,
                receivedElapsedRealtimeMillis = rawFix.receivedElapsedRealtimeMillis,
            )
            sourceFailure = false
            publishLocked()
            scheduleFixExpiryLocked()
        }
    }

    private fun onSatelliteEvent(
        event: GpsSatelliteEvent,
        visible: Int = visibleSatelliteCount,
        usedInFix: Int = satellitesUsedInFix,
    ) {
        synchronized(stateLock) {
            when (event) {
                GpsSatelliteEvent.STARTED -> sourceFailure = false
                GpsSatelliteEvent.STOPPED -> {
                    latestFix = null
                    rawNmeaFixCache.clear()
                    visibleSatelliteCount = 0
                    satellitesUsedInFix = 0
                }
                GpsSatelliteEvent.FIRST_FIX -> sourceFailure = false
                GpsSatelliteEvent.STATUS_CHANGED -> {
                    visibleSatelliteCount = visible
                    satellitesUsedInFix = usedInFix
                }
            }
            publishLocked()
            scheduleFixExpiryLocked()
        }
    }

    private fun unavailableStateLocked(): GpsStatusState? {
        return basicUnavailableStateLocked()
            ?: GpsStatusState.UNAVAILABLE.takeIf { sourceFailure }
    }

    private fun basicUnavailableStateLocked(): GpsStatusState? {
        val context = applicationContext ?: return GpsStatusState.UNAVAILABLE
        val manager = locationManager ?: return GpsStatusState.UNAVAILABLE
        if (!hasFineLocationPermission(context)) return GpsStatusState.PERMISSION_REQUIRED
        return basicUnavailableStateLocked(manager)
    }

    private fun basicUnavailableStateLocked(manager: LocationManager): GpsStatusState? {
        val enabled = try {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (error: Exception) {
            Log.w(TAG, "Could not read GPS provider state", error)
            false
        }
        if (!enabled) return GpsStatusState.PROVIDER_DISABLED
        return null
    }

    private fun snapshotLocked(): GpsStatusSnapshot {
        val unavailableState = unavailableStateLocked()
        val freshFix = latestFix?.takeIf(::isFresh)
        return GpsStatusSnapshot(
            state = unavailableState ?: if (freshFix == null) {
                GpsStatusState.SEARCHING
            } else {
                GpsStatusState.FIXED
            },
            visibleSatelliteCount = visibleSatelliteCount,
            satellitesUsedInFix = satellitesUsedInFix,
            fix = freshFix,
        )
    }

    private fun isFresh(fix: GpsLocationFix): Boolean =
        isFreshGpsLocationFix(
            fix = fix,
            nowElapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            maximumAgeMillis = FRESH_FIX_AGE_MILLIS,
        )

    private fun scheduleFixExpiryLocked() {
        mainHandler.removeCallbacks(fixExpiry)
        val fix = latestFix ?: return
        if (!isFresh(fix)) return
        val delay = (
            fix.receivedElapsedRealtimeMillis +
                FRESH_FIX_AGE_MILLIS -
                SystemClock.elapsedRealtime() +
                1L
            )
            .coerceAtLeast(1L)
        mainHandler.postDelayed(fixExpiry, delay)
    }

    @SuppressLint("MissingPermission")
    private fun stopMonitoringLocked() {
        mainHandler.removeCallbacks(fixExpiry)
        satelliteStatusMonitor?.let { monitor ->
            satelliteStatusMonitor = null
            mainHandler.post {
                runCatching { monitor.close() }
                    .onFailure { Log.w(TAG, "Could not unsubscribe GPS satellite status", it) }
            }
        }
        rawNmeaMonitor?.let { monitor ->
            rawNmeaMonitor = null
            mainHandler.post {
                runCatching { monitor.close() }
                    .onFailure { Log.w(TAG, "Could not unsubscribe raw GPS NMEA", it) }
            }
        }
        if (locationUpdatesRegistered) {
            runCatching { locationManager?.removeUpdates(locationListener) }
                .onFailure { Log.w(TAG, "Could not unsubscribe GPS updates", it) }
        }
        locationUpdatesRegistered = false
        monitoring = false
        latestFix = null
        rawNmeaFixCache.clear()
        visibleSatelliteCount = 0
        satellitesUsedInFix = 0
    }

    private fun publishLocked() {
        val snapshot = snapshotLocked()
        observers.keys.toList().forEach { observerId ->
            mainHandler.post {
                val observer = synchronized(stateLock) { observers[observerId] } ?: return@post
                runCatching { observer(snapshot) }
                    .onFailure { Log.w(TAG, "GPS status observer failed", it) }
            }
        }
    }

    private fun hasFineLocationPermission(context: Context): Boolean =
        context.checkCallingOrSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}

internal enum class GpsSatelliteEvent {
    STARTED,
    STOPPED,
    FIRST_FIX,
    STATUS_CHANGED,
}

@Suppress("DEPRECATION")
private class LegacyGpsStatusMonitor(
    private val locationManager: LocationManager,
    private val onEvent: (GpsSatelliteEvent, Int, Int) -> Unit,
) : AutoCloseable {
    private val listener = GpsStatus.Listener { event ->
        val satelliteCounts = if (event == GpsStatus.GPS_EVENT_SATELLITE_STATUS) {
            val satellites = try {
                locationManager.getGpsStatus(null)?.satellites
            } catch (_: SecurityException) {
                null
            }
            satellites?.let {
                var visible = 0
                var usedInFix = 0
                for (satellite in it) {
                    visible++
                    if (satellite.usedInFix()) usedInFix++
                }
                visible to usedInFix
            } ?: (0 to 0)
        } else {
            0 to 0
        }
        val statusEvent = when (event) {
            GpsStatus.GPS_EVENT_STARTED -> GpsSatelliteEvent.STARTED
            GpsStatus.GPS_EVENT_STOPPED -> GpsSatelliteEvent.STOPPED
            GpsStatus.GPS_EVENT_FIRST_FIX -> GpsSatelliteEvent.FIRST_FIX
            else -> GpsSatelliteEvent.STATUS_CHANGED
        }
        onEvent(statusEvent, satelliteCounts.first, satelliteCounts.second)
    }

    fun start() {
        val registered = try {
            locationManager.addGpsStatusListener(listener)
        } catch (error: SecurityException) {
            throw IllegalStateException("Fine location permission is required for GPS status", error)
        }
        check(registered) {
            "GPS satellite status listener was rejected"
        }
    }

    override fun close() {
        locationManager.removeGpsStatusListener(listener)
    }
}

@Suppress("DEPRECATION")
private class LegacyGpsNmeaMonitor(
    private val locationManager: LocationManager,
    private val onNmeaReceived: (Long, String) -> Unit,
) : AutoCloseable {
    private val listener = GpsStatus.NmeaListener(onNmeaReceived)

    @SuppressLint("MissingPermission")
    fun start() {
        check(locationManager.addNmeaListener(listener)) {
            "GPS NMEA listener was rejected"
        }
    }

    override fun close() {
        locationManager.removeNmeaListener(listener)
    }
}

internal fun isFreshGpsLocationFix(
    fix: GpsLocationFix,
    nowElapsedRealtimeMillis: Long,
    maximumAgeMillis: Long,
): Boolean =
    nowElapsedRealtimeMillis - fix.receivedElapsedRealtimeMillis in 0..maximumAgeMillis

private const val NANOS_PER_MILLISECOND = 1_000_000L
