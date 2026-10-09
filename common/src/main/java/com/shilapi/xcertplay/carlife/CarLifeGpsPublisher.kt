package com.shilapi.xcertplay.carlife

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.location.GpsLocationFix
import com.shilapi.xcertplay.location.GpsStatusMonitor
import com.shilapi.xcertplay.location.GpsStatusSnapshot
import com.shilapi.xcertplay.location.GpsStatusState
import java.io.Closeable
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin

internal fun interface CarLifeGpsSource {
    fun observe(observer: (GpsStatusSnapshot) -> Unit): AutoCloseable
}

internal interface CarLifeGpsPublisher : Closeable {
    fun start()
    fun setReportingEnabled(enabled: Boolean)
}

internal fun interface CarLifeGpsPublisherFactory {
    fun create(context: Context, sender: CarLifeFrameSender): CarLifeGpsPublisher
}

internal object NoOpCarLifeGpsPublisher : CarLifeGpsPublisher {
    override fun start() = Unit
    override fun setReportingEnabled(enabled: Boolean) = Unit
    override fun close() = Unit
}

internal object AndroidCarLifeGpsPublisherFactory : CarLifeGpsPublisherFactory {
    override fun create(
        context: Context,
        sender: CarLifeFrameSender,
    ): CarLifeGpsPublisher {
        val appContext = context.applicationContext
        if (!AirPlayPersistence.loadLocationReportingEnabled(appContext)) {
            return NoOpCarLifeGpsPublisher
        }
        return DefaultCarLifeGpsPublisher(
            source = CarLifeGpsSource { observer ->
                GpsStatusMonitor.observe(appContext, observer)
            },
            sender = sender,
        )
    }
}

internal class DefaultCarLifeGpsPublisher(
    private val source: CarLifeGpsSource,
    private val sender: CarLifeFrameSender,
    private val elapsedRealtimeMillis: () -> Long = SystemClock::elapsedRealtime,
    private val maximumFixAgeMillis: Long = MAXIMUM_FIX_AGE_MILLIS,
    private val minimumSendIntervalMillis: Long = MINIMUM_SEND_INTERVAL_MILLIS,
) : CarLifeGpsPublisher {
    private val lock = Any()
    private var subscription: AutoCloseable? = null
    private var started = false
    private var reportingEnabled = false
    private var lastSentElapsedRealtimeMillis: Long? = null

    override fun start() {
        val subscriptionToClose = synchronized(lock) {
            if (started) return
            started = true
            reconcileSubscriptionLocked()
        }
        subscriptionToClose?.closeBestEffort()
    }

    override fun setReportingEnabled(enabled: Boolean) {
        val subscriptionToClose = synchronized(lock) {
            if (reportingEnabled != enabled) {
                reportingEnabled = enabled
                lastSentElapsedRealtimeMillis = null
            }
            reconcileSubscriptionLocked()
        }
        subscriptionToClose?.closeBestEffort()
    }

    override fun close() {
        val owned = synchronized(lock) {
            val current = subscription
            subscription = null
            started = false
            reportingEnabled = false
            lastSentElapsedRealtimeMillis = null
            current
        }
        owned?.closeBestEffort()
    }

    private fun onSnapshot(snapshot: GpsStatusSnapshot) {
        val fix = snapshot.fix ?: return
        if (snapshot.state != GpsStatusState.FIXED) return
        val now = elapsedRealtimeMillis()
        if (!isUsable(fix, now)) return
        synchronized(lock) {
            if (!started || !reportingEnabled) return
            val lastSent = lastSentElapsedRealtimeMillis
            if (lastSent != null && now - lastSent < minimumSendIntervalMillis) return
            val sent = sender.send(
                CarLifeFrame(
                    channel = CarLifeChannel.COMMAND,
                    serviceType = CarLifeService.CAR_GPS,
                    payload = CarLifeProtoCodec.encode(
                        fix.toCarLifeGps(
                            satellitesUsed = snapshot.satellitesUsedInFix,
                            satellitesVisible = snapshot.visibleSatelliteCount,
                        ),
                    ),
                ),
            )
            if (sent) lastSentElapsedRealtimeMillis = now
        }
    }

    private fun isUsable(fix: GpsLocationFix, nowElapsedRealtimeMillis: Long): Boolean {
        if (!fix.latitudeDegrees.isFinite() || !fix.longitudeDegrees.isFinite()) return false
        if (fix.latitudeDegrees !in -90.0..90.0) return false
        if (fix.longitudeDegrees !in -180.0..180.0) return false
        if (fix.latitudeDegrees == 0.0 && fix.longitudeDegrees == 0.0) return false
        return nowElapsedRealtimeMillis - fix.receivedElapsedRealtimeMillis in
            0..maximumFixAgeMillis
    }

    private fun reconcileSubscriptionLocked(): AutoCloseable? {
        if (!started || !reportingEnabled) {
            val current = subscription
            subscription = null
            return current
        }
        if (subscription == null) {
            subscription = runCatching {
                source.observe(::onSnapshot)
            }.onFailure { error ->
                Log.w(TAG, "Could not subscribe to CarLife GPS source", error)
            }.getOrNull()
        }
        return null
    }

    private fun AutoCloseable.closeBestEffort() {
        runCatching { close() }
            .onFailure { error -> Log.w(TAG, "Could not unsubscribe CarLife GPS source", error) }
    }

    internal companion object {
        private const val TAG = "CarLifeGps"
        const val MAXIMUM_FIX_AGE_MILLIS = 30_000L
        const val MINIMUM_SEND_INTERVAL_MILLIS = 1_000L
    }
}

private fun GpsLocationFix.toCarLifeGps(
    satellitesUsed: Int,
    satellitesVisible: Int,
): CarLifeCarGps {
    val utc = timestampMillis.takeIf { it > 0L }?.let { timestamp ->
        Calendar.getInstance(UTC).apply { timeInMillis = timestamp }
    }
    val normalizedHeading = bearingDegrees
        ?.takeIf(Double::isFinite)
        ?.let { ((it % 360.0) + 360.0) % 360.0 }
    val speed = speedMetersPerSecond
        ?.takeIf { it.isFinite() && it >= 0.0 }
    val headingRadians = normalizedHeading?.let(Math::toRadians)
    return CarLifeCarGps(
        antennaState = 0,
        signalQuality = 0,
        latitude = scaledSigned(latitudeDegrees, 1_000_000.0),
        longitude = scaledSigned(longitudeDegrees, 1_000_000.0),
        height = scaledSigned(altitudeMeters ?: 0.0, 10.0),
        speed = scaledUnsigned(speed ?: 0.0, 100.0),
        heading = scaledUnsigned(normalizedHeading ?: 0.0, 10.0),
        year = utc?.get(Calendar.YEAR) ?: 0,
        month = utc?.get(Calendar.MONTH)?.plus(1) ?: 0,
        day = utc?.get(Calendar.DAY_OF_MONTH) ?: 0,
        hours = utc?.get(Calendar.HOUR_OF_DAY) ?: 0,
        minutes = utc?.get(Calendar.MINUTE) ?: 0,
        seconds = utc?.get(Calendar.SECOND) ?: 0,
        fix = 0,
        hdop = 0,
        pdop = scaledUnsigned(accuracyMeters ?: 0.0, 10.0),
        vdop = 0,
        satellitesUsed = satellitesUsed.coerceAtLeast(0),
        satellitesVisible = satellitesVisible.coerceAtLeast(0),
        horizontalPositionError = 0,
        verticalPositionError = 0,
        northSpeed = if (speed != null && headingRadians != null) {
            scaledSigned(speed * cos(headingRadians), 100.0)
        } else {
            0
        },
        eastSpeed = if (speed != null && headingRadians != null) {
            scaledSigned(speed * sin(headingRadians), 100.0)
        } else {
            0
        },
        verticalSpeed = 0,
        timestampMillis = timestampMillis.coerceAtLeast(0L),
    )
}

private fun scaledSigned(value: Double, scale: Double): Int {
    if (!value.isFinite()) return 0
    return (value * scale).coerceIn(Int.MIN_VALUE.toDouble(), Int.MAX_VALUE.toDouble()).toInt()
}

private fun scaledUnsigned(value: Double, scale: Double): Int {
    if (!value.isFinite()) return 0
    return (value * scale).coerceIn(0.0, Int.MAX_VALUE.toDouble()).toInt()
}

private val UTC: TimeZone = TimeZone.getTimeZone("UTC")
