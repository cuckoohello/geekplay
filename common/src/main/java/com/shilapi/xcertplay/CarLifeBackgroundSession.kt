package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.os.Build
import android.view.View
import com.shilapi.xcertplay.carlife.CarLifeConnectionController
import com.shilapi.xcertplay.carlife.CarLifeController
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

    private var appContext: Context? = null
    private var controller: CarLifeConnectionController? = null
    private var projectionView: View? = null
    private var owner: Any? = null
    private var statusObserver: ((CarLifeStatus) -> Unit)? = null
    private var viewObserver: ((View?) -> Unit)? = null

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

    private fun ensureService(context: Context) {
        val service = Intent(context, GeekPlaySessionService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service)
        } else {
            context.startService(service)
        }
    }
}
