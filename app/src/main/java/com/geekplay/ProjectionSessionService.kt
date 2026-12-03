package com.geekplay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.geekplay.application.ProjectionPhase

/**
 * Keeps the process hosting the single projection owner alive while the UI is backgrounded.
 *
 * This service does not own protocol state. It only supplies Android foreground-process priority
 * and a user-visible stop action for the process-wide ProjectionApplication.
 */
class ProjectionSessionService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var startupDeadlineElapsedRealtime = 0L
    private var observedProjectionOwnership = false
    private var disconnectActionVisible: Boolean? = null
    private val monitor = object : Runnable {
        override fun run() {
            val projection = hostApplication().projectionApplication
            if (projection.phase != ProjectionPhase.IDLE) {
                observedProjectionOwnership = true
            }
            ProjectionWidgetProvider.refreshFromOwner(this@ProjectionSessionService, projection, observedProjectionOwnership)
            updateForegroundNotification(
                canDisconnect = projection.canDisconnectFromNotification(),
            )
            val startupDeadlineReached =
                SystemClock.elapsedRealtime() >= startupDeadlineElapsedRealtime
            if (
                !shouldKeepProjectionSessionService(
                    phase = projection.phase,
                    observedProjectionOwnership = observedProjectionOwnership,
                    startupDeadlineReached = startupDeadlineReached,
                )
            ) {
                stopForegroundCompat()
                stopSelf()
            } else {
                mainHandler.postDelayed(this, STATE_POLL_MILLIS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopActiveProjection()
            return START_NOT_STICKY
        }
        val projection = hostApplication().projectionApplication
        startupDeadlineElapsedRealtime =
            SystemClock.elapsedRealtime() + STARTUP_GRACE_MILLIS
        observedProjectionOwnership = projection.phase != ProjectionPhase.IDLE
        updateForegroundNotification(
            canDisconnect = projection.canDisconnectFromNotification(),
            force = true,
        )
        mainHandler.removeCallbacks(monitor)
        mainHandler.post(monitor)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) = Unit

    override fun onDestroy() {
        mainHandler.removeCallbacks(monitor)
        ProjectionWidgetProvider.refreshFromOwner(this, hostApplication().projectionApplication, observedProjectionOwnership)
        super.onDestroy()
    }

    private fun stopActiveProjection() {
        hostApplication().projectionApplication.disconnectByUser(SESSION_STOP_WARNING_MILLIS)
        mainHandler.removeCallbacks(monitor)
        mainHandler.post(monitor)
    }

    private fun notification(canDisconnect: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, ProjectionLauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            immutableUpdateFlags(),
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, ProjectionSessionService::class.java).setAction(ACTION_STOP),
            immutableUpdateFlags(),
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.projection_background_active))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (canDisconnect) {
            builder.addAction(
                Notification.Action.Builder(
                    R.mipmap.ic_launcher,
                    getString(R.string.projection_background_disconnect),
                    stop,
                ).build(),
            )
        }
        return builder.build()
    }

    private fun updateForegroundNotification(
        canDisconnect: Boolean,
        force: Boolean = false,
    ) {
        if (!force && disconnectActionVisible == canDisconnect) return
        disconnectActionVisible = canDisconnect
        startForegroundCompat(notification(canDisconnect))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.projection_background_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    private fun immutableUpdateFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE
            } else {
                0
            }

    private fun hostApplication(): ProjectionHostApplication =
        application as ProjectionHostApplication

    companion object {
        private const val CHANNEL_ID = "projection-session"
        private const val NOTIFICATION_ID = 1001
        private const val STATE_POLL_MILLIS = 1_000L
        private const val STARTUP_GRACE_MILLIS = 60_000L
        private const val SESSION_STOP_WARNING_MILLIS = 4_000L
        private const val ACTION_STOP = "com.geekplay.action.STOP_PROJECTION"

        fun start(context: Context) {
            val intent = Intent(context, ProjectionSessionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

internal fun shouldKeepProjectionSessionService(
    phase: ProjectionPhase,
    observedProjectionOwnership: Boolean,
    startupDeadlineReached: Boolean,
): Boolean =
    phase != ProjectionPhase.IDLE ||
        !observedProjectionOwnership && !startupDeadlineReached

private fun com.geekplay.application.ProjectionApplication.canDisconnectFromNotification(): Boolean =
    !userDisconnected && phase in setOf(ProjectionPhase.RUNNING, ProjectionPhase.RECOVERING)
