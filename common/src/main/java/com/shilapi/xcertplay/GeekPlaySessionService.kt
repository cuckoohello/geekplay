package com.shilapi.xcertplay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.shilapi.xcertplay.host.R

/** Keeps an explicitly started connection alive when another car app is in the foreground. */
class GeekPlaySessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID)
            if (
                CarLifeBackgroundSession.hasSession() &&
                CarLifeBackgroundSession.acceptsResume(requestId)
            ) {
                CarLifeBackgroundSession.stop()
                stopSelf()
            } else if (
                CarPlayBackgroundSession.hasSession() &&
                CarPlayBackgroundSession.acceptsResume(requestId)
            ) {
                CarPlayBackgroundSession.stop(this)
                stopSelf()
            } else if (
                !CarPlayBackgroundSession.hasSession() &&
                !CarLifeBackgroundSession.hasSession()
            ) {
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (
            !CarPlayBackgroundSession.hasSession() &&
            !CarLifeBackgroundSession.hasSession()
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val localizedContext = AirPlayPersistence.loadAppLanguage(this).wrap(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    localizedContext.getString(R.string.notification_channel_carplay),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val carLifeRequest = CarLifeBackgroundSession.request
        val openIntent = CarLifeBackgroundSession.resumeIntent(this) ?: Intent(
            this,
            CarPlayHostActivity::class.java,
        ).putExtra(EXTRA_REQUEST_ID, CarPlayBackgroundSession.request?.id)
        val open = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            pendingIntentFlags,
        )
        val requestId = carLifeRequest?.id ?: CarPlayBackgroundSession.request?.id
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, GeekPlaySessionService::class.java).setAction(ACTION_STOP)
                .putExtra(EXTRA_REQUEST_ID, requestId),
            pendingIntentFlags,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else {
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_geekplay_notification)
            .setContentTitle(localizedContext.getString(R.string.app_name))
            .setContentText(localizedContext.getString(
                when {
                    carLifeRequest != null && CarLifeBackgroundSession.active ->
                        R.string.carlife_connected_notification
                    carLifeRequest != null -> R.string.carlife_connecting_notification
                    CarPlayBackgroundSession.active -> R.string.host_connected_notification
                    CarPlayBackgroundSession.cleaning &&
                        CarPlayBackgroundSession.request?.resumeAfterCleanup == true -> R.string.host_cleanup_recovery
                    CarPlayBackgroundSession.request?.blocker == com.shilapi.xcertplay.network.WirelessNetworkBlocker.PERMISSION -> R.string.host_permission_recovery
                    CarPlayBackgroundSession.request?.blocker in setOf(
                        com.shilapi.xcertplay.network.WirelessNetworkBlocker.CONFIGURATION,
                        com.shilapi.xcertplay.network.WirelessNetworkBlocker.UNSUPPORTED,
                    ) -> R.string.host_configuration_recovery
                    CarPlayBackgroundSession.request?.blocker != null -> R.string.host_network_recovery
                    else -> R.string.host_connecting_notification
                },
            ))
            .setOnlyAlertOnce(true)
            .setContentIntent(open).setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    R.drawable.ic_geekplay_notification,
                    localizedContext.getString(R.string.disconnect),
                    stop,
                ).build(),
            )
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (Build.VERSION.SDK_INT >= 30 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(1, notification, types)
        } else startForeground(1, notification)
        return START_NOT_STICKY
    }
    override fun onTaskRemoved(rootIntent: Intent?) {
        CarLifeBackgroundSession.stop()
        CarPlayBackgroundSession.stop(this)
        stopSelf()
    }
    companion object {
        const val ACTION_STOP = "com.shihab.geekplay.DISCONNECT"
        const val EXTRA_REQUEST_ID = "connection_request_id"
        private const val CHANNEL = "geekplay_connection"
    }
}
