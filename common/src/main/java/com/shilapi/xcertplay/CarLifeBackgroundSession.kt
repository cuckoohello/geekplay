package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.shilapi.xcertplay.carlife.CarLifeConnectionController
import com.shilapi.xcertplay.carlife.CarLifeController
import com.shilapi.xcertplay.carlife.CarLifeFailure
import com.shilapi.xcertplay.carlife.CarLifeFailureKind
import com.shilapi.xcertplay.carlife.CarLifeStatus
import com.shilapi.xcertplay.carlife.CarLifeTransport
import com.shilapi.xcertplay.carlife.WirelessCarLifeController
import java.util.UUID

internal data class CarLifeBackgroundRequest(
    val transport: CarLifeTransport,
    val sppValidationOnly: Boolean,
    val repairBluetoothAddress: String?,
    val id: String = UUID.randomUUID().toString(),
)

internal fun interface CarLifeControllerFactory {
    fun create(
        context: Context,
        request: CarLifeBackgroundRequest,
        initialDevice: UsbDevice?,
        reportStatus: (CarLifeStatus) -> Unit,
        onProjectionView: (View?) -> Unit,
    ): CarLifeConnectionController
}

private object AndroidCarLifeControllerFactory : CarLifeControllerFactory {
    override fun create(
        context: Context,
        request: CarLifeBackgroundRequest,
        initialDevice: UsbDevice?,
        reportStatus: (CarLifeStatus) -> Unit,
        onProjectionView: (View?) -> Unit,
    ): CarLifeConnectionController = when (request.transport) {
        CarLifeTransport.USB_AOA -> CarLifeController(
            activity = context,
            initialDevice = requireNotNull(initialDevice),
            reportStatus = reportStatus,
            onProjectionView = onProjectionView,
        )
        CarLifeTransport.WIFI_HOTSPOT,
        CarLifeTransport.WIFI_DIRECT -> WirelessCarLifeController(
            activity = context,
            transport = request.transport,
            reportStatus = reportStatus,
            onProjectionView = onProjectionView,
            sppValidationOnly = request.sppValidationOnly,
            repairBluetoothAddress = request.repairBluetoothAddress,
        )
    }
}

/** Owns a CarLife controller independently from the projection Activity. */
internal object CarLifeBackgroundSession {
    @Volatile
    var request: CarLifeBackgroundRequest? = null
        private set

    @Volatile
    var status: CarLifeStatus? = null
        private set

    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    var projectionForeground: Boolean = false

    @Volatile
    var retryAtElapsedRealtimeMillis: Long = 0L
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var controller: CarLifeConnectionController? = null
    private var projectionView: View? = null
    private var owner: Any? = null
    private var statusObserver: ((CarLifeStatus) -> Unit)? = null
    private var viewObserver: ((View?) -> Unit)? = null
    private var retryAttempt = 0
    private var retryRequestId: String? = null
    private val automaticRetry = Runnable {
        val retryController = synchronized(this) {
            if (retryRequestId == null || request?.id != retryRequestId) {
                null
            } else {
                retryRequestId = null
                retryAtElapsedRealtimeMillis = 0L
                controller
            }
        }
        retryController?.retry()
    }

    @Synchronized
    fun hasSession(): Boolean = request != null && controller != null

    @Synchronized
    fun isOwner(candidate: Any): Boolean = owner === candidate

    @Synchronized
    fun acceptsResume(requestId: String?): Boolean =
        requestId == null || request?.id == requestId

    @Synchronized
    fun claim(
        context: Context,
        candidate: Any,
        requested: CarLifeBackgroundRequest,
        initialDevice: UsbDevice?,
        reportStatus: (CarLifeStatus) -> Unit,
        onProjectionView: (View?) -> Unit,
        controllerFactory: CarLifeControllerFactory = AndroidCarLifeControllerFactory,
    ): CarLifeConnectionController {
        val existingRequest = request
        if (
            existingRequest != null &&
            existingRequest.transport == requested.transport &&
            existingRequest.sppValidationOnly == requested.sppValidationOnly &&
            existingRequest.repairBluetoothAddress.equals(
                requested.repairBluetoothAddress,
                ignoreCase = true,
            )
        ) {
            val existingController = requireNotNull(controller)
            bind(candidate, reportStatus, onProjectionView)
            return existingController
        }

        clear(stopService = false)
        val applicationContext = context.applicationContext
        appContext = applicationContext
        request = requested
        owner = candidate
        statusObserver = reportStatus
        viewObserver = onProjectionView
        val nextController = try {
            controllerFactory.create(
                applicationContext,
                requested,
                initialDevice,
                ::recordStatus,
                ::recordProjectionView,
            )
        } catch (error: Throwable) {
            clear(stopService = true)
            throw error
        }
        controller = nextController
        try {
            ensureService(applicationContext)
        } catch (error: RuntimeException) {
            clear(stopService = true)
            throw error
        }
        return nextController
    }

    @Synchronized
    fun releaseUi(candidate: Any) {
        if (owner !== candidate) return
        owner = null
        statusObserver = null
        viewObserver = null
        projectionForeground = false
    }

    @Synchronized
    fun stop() {
        clear(stopService = true)
    }

    @Synchronized
    fun retryNow() {
        cancelRetryLocked(resetAttempts = false)
        controller?.retry()
    }

    @Synchronized
    fun isRetryScheduled(): Boolean = retryRequestId != null

    @Synchronized
    fun resumeIntent(context: Context): Intent? {
        val current = request ?: return null
        return when (current.transport) {
            CarLifeTransport.USB_AOA -> Intent(context, CarLifeHostActivity::class.java)
            CarLifeTransport.WIFI_HOTSPOT -> CarLifeHostActivity.wirelessHotspotIntent(context)
            CarLifeTransport.WIFI_DIRECT -> CarLifeHostActivity.wirelessDirectIntent(context)
        }.putExtra(GeekPlaySessionService.EXTRA_REQUEST_ID, current.id)
    }

    @Synchronized
    private fun bind(
        candidate: Any,
        reportStatus: (CarLifeStatus) -> Unit,
        onProjectionView: (View?) -> Unit,
    ) {
        owner = candidate
        statusObserver = reportStatus
        viewObserver = onProjectionView
        status?.let(reportStatus)
        onProjectionView(projectionView)
    }

    private fun recordStatus(next: CarLifeStatus) {
        val context = synchronized(this) {
            status = next
            active = next is CarLifeStatus.Running
            updateAutomaticRecoveryLocked(next)
            statusObserver?.invoke(next)
            appContext
        }
        context?.let { runCatching { ensureService(it) } }
    }

    private fun recordProjectionView(next: View?) {
        synchronized(this) {
            projectionView = next
            viewObserver?.invoke(next)
        }
    }

    private fun clear(stopService: Boolean) {
        cancelRetryLocked(resetAttempts = true)
        controller?.close()
        controller = null
        projectionView = null
        request = null
        status = null
        active = false
        projectionForeground = false
        owner = null
        statusObserver = null
        viewObserver = null
        if (stopService && !CarPlayBackgroundSession.hasSession()) {
            appContext?.stopService(Intent(appContext, GeekPlaySessionService::class.java))
        }
        appContext = null
    }

    private fun updateAutomaticRecoveryLocked(next: CarLifeStatus) {
        when (next) {
            CarLifeStatus.Running -> cancelRetryLocked(resetAttempts = true)
            is CarLifeStatus.Failed -> scheduleRetryLocked(next.error)
            else -> cancelRetryLocked(resetAttempts = false)
        }
    }

    private fun scheduleRetryLocked(failure: CarLifeFailure) {
        if (!shouldAutomaticallyRecover(request, failure)) {
            cancelRetryLocked(resetAttempts = false)
            return
        }
        if (retryRequestId != null) return
        val currentRequest = request ?: return
        val delayMillis = RETRY_BACKOFF_MILLIS[
            retryAttempt.coerceAtMost(RETRY_BACKOFF_MILLIS.lastIndex)
        ]
        retryAttempt++
        retryRequestId = currentRequest.id
        retryAtElapsedRealtimeMillis = SystemClock.elapsedRealtime() + delayMillis
        mainHandler.postDelayed(automaticRetry, delayMillis)
    }

    private fun cancelRetryLocked(resetAttempts: Boolean) {
        mainHandler.removeCallbacks(automaticRetry)
        retryRequestId = null
        retryAtElapsedRealtimeMillis = 0L
        if (resetAttempts) retryAttempt = 0
    }

    private fun ensureService(context: Context) {
        val service = Intent(context, GeekPlaySessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service)
        } else {
            context.startService(service)
        }
    }

    internal fun shouldAutomaticallyRecover(
        request: CarLifeBackgroundRequest?,
        failure: CarLifeFailure,
    ): Boolean =
        request != null &&
            !request.sppValidationOnly &&
            request.repairBluetoothAddress == null &&
            failure.retryable &&
            failure.kind != CarLifeFailureKind.DEVICE_DETACHED

    internal val RETRY_BACKOFF_MILLIS = longArrayOf(5_000L, 10_000L, 20_000L, 30_000L)
}
