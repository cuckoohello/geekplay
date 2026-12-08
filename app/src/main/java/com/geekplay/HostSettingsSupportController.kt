package com.geekplay

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.geekplay.platform.android.location.AndroidVehicleLocationSource
import com.geekplay.platform.android.location.AndroidLocationAvailability
import com.geekplay.ui.host.HostLocationUiState
import com.geekplay.ui.host.HostLocationStatus
import com.geekplay.ui.host.HostLocationProvider
import com.geekplay.ui.host.HostLocationSharingStatus
import com.geekplay.application.ProjectionPhase
import com.geekplay.projection.ConnectionMethodKey
import com.geekplay.ui.host.HostDaytimeRunningLightUiState
import com.geekplay.ui.host.HostProjectionControllerMaintenanceUiState
import com.geekplay.ui.host.HostMaintenanceCommand
import java.io.Closeable

internal data class HostSettingsSupportUiState(
    val daytimeRunningLight: HostDaytimeRunningLightUiState,
    val projectionControllerMaintenance: HostProjectionControllerMaintenanceUiState,
    val audioChannelSample: com.geekplay.ui.host.HostAudioChannelSampleUiState,
)

/**
 * Product-level settings support state shared by every protocol coordinator.
 *
 * Vehicle controls and projection-controller maintenance do not acquire a
 * protocol session. This controller observes their existing single owners and exposes one mapped
 * UI snapshot plus narrow commands. It is deliberately not a protocol coordinator base class.
 */
internal class HostSettingsSupportController(
    private val context: Context,
    private val daytimeRunningLight: DaytimeRunningLightCoordinator,
    private val maintenance: ProjectionControllerMaintenanceCoordinator,
    private val projectionPhase: () -> ProjectionPhase,
    private val locationSource: AndroidVehicleLocationSource? = null,
    private val locationReporting: LocationSharingState? = null,
) : Closeable {
    private val lock = Any()
    private val observers = linkedSetOf<() -> Unit>()
    private val sourceObservations: List<Closeable>
    private var closed = false
    private val handler = Handler(Looper.getMainLooper())
    private var locationPageVisible = false
    private var locationForeground = true
    private var locationEnabled = false
    private var locationPreview: Closeable? = null
    private var locationAttempted = false
    private val locationTick = object : Runnable {
        override fun run() {
            if (closed || !locationForeground || !locationPageVisible || !locationEnabled) return
            publish()
            handler.postDelayed(this, 1_000L)
        }
    }
    private var audioChannelSample = com.geekplay.ui.host.HostAudioChannelSampleUiState()
    private val audioSamplePlayer = com.geekplay.platform.android.audio.AudioChannelSamplePlayer(context) {
        audioChannelSample = audioChannelSample.copy(status = com.geekplay.ui.host.HostAudioChannelSampleStatus.STOPPED)
        publish()
    }

    init {
        sourceObservations = listOf(
            daytimeRunningLight.observe {
                publish()
            },
            maintenance.observe {
                publish()
            },
        )
    }

    fun observe(observer: () -> Unit): Closeable {
        synchronized(lock) {
            if (closed) return Closeable {}
            observers += observer
        }
        observer()
        return Closeable {
            synchronized(lock) {
                observers -= observer
            }
        }
    }

    fun uiState(): HostSettingsSupportUiState {
        val maintenanceState = maintenance.snapshot()
        return HostSettingsSupportUiState(
            daytimeRunningLight = daytimeRunningLight.state.toHostUiState(),
            projectionControllerMaintenance =
                ProjectionControllerMaintenanceUiStateMapper.map(
                    context = context,
                    supported = maintenanceState.supported,
                    projectionPhase = projectionPhase(),
                    loading = maintenanceState.loading,
                    failure = maintenanceState.failureType,
                    failureDetail = maintenanceState.failureDetail,
                    snapshot = maintenanceState.snapshot,
                    progressStage = maintenanceState.progressStage,
                ),
            audioChannelSample = audioChannelSample,
        )
    }

    fun playAudioChannel(channel: Int): Boolean {
        val result = audioSamplePlayer.play(channel)
        audioChannelSample = when (result) {
            com.geekplay.platform.android.audio.AudioChannelSampleResult.Playing ->
                com.geekplay.ui.host.HostAudioChannelSampleUiState(channel, com.geekplay.ui.host.HostAudioChannelSampleStatus.PLAYING)
            com.geekplay.platform.android.audio.AudioChannelSampleResult.FocusRejected ->
                com.geekplay.ui.host.HostAudioChannelSampleUiState(channel, com.geekplay.ui.host.HostAudioChannelSampleStatus.FOCUS_REJECTED)
            is com.geekplay.platform.android.audio.AudioChannelSampleResult.Failed ->
                com.geekplay.ui.host.HostAudioChannelSampleUiState(channel, com.geekplay.ui.host.HostAudioChannelSampleStatus.FAILED, result.message)
        }
        return result == com.geekplay.platform.android.audio.AudioChannelSampleResult.Playing
    }

    fun stopAudioChannel() {
        audioSamplePlayer.close()
        audioChannelSample = com.geekplay.ui.host.HostAudioChannelSampleUiState()
        publish()
    }

    fun setLocationPageVisible(visible: Boolean, enabled: Boolean) {
        if (closed) return
        val changed = locationPageVisible != visible || locationEnabled != enabled
        locationPageVisible = visible
        locationEnabled = enabled
        if (changed) {
            handler.removeCallbacks(locationTick)
            locationPreview?.close()
            locationPreview = null
            locationAttempted = false
            if (locationForeground && visible && enabled) handler.post(locationTick)
        }
    }

    fun setLocationForeground(foreground: Boolean) {
        if (locationForeground == foreground) return
        locationForeground = foreground
        handler.removeCallbacks(locationTick)
        locationPreview?.close()
        locationPreview = null
        locationAttempted = false
        if (foreground && locationPageVisible && locationEnabled) handler.post(locationTick)
    }

    fun updateLocationEnabled(enabled: Boolean) {
        val changed = locationEnabled != enabled
        setLocationPageVisible(locationPageVisible, enabled)
        if (changed) publish()
    }

    fun locationUiState(enabled: Boolean, sharingConnected: Boolean): HostLocationUiState {
        setLocationPageVisible(locationPageVisible, enabled)
        if (!enabled) return HostLocationUiState()
        val snapshot = locationSource?.snapshot()
        if (snapshot?.availability == AndroidLocationAvailability.PERMISSION_REQUIRED && locationPreview != null) {
            locationPreview?.close()
            locationPreview = null
            locationAttempted = false
        }
        if (locationForeground && locationPageVisible && !locationAttempted && snapshot != null &&
            snapshot.availability != AndroidLocationAvailability.PERMISSION_REQUIRED &&
            snapshot.availability != AndroidLocationAvailability.UNAVAILABLE
        ) {
            locationAttempted = true
            locationPreview = locationSource?.observe {}
        }
        val current = locationSource?.snapshot() ?: snapshot
        val fix = current?.fix
        val age = fix?.let { (SystemClock.elapsedRealtime() - it.receivedElapsedRealtimeMillis).coerceAtLeast(0) }
        val status = when {
            current == null -> HostLocationStatus.UNAVAILABLE
            !current.hasPrecisePermission -> HostLocationStatus.PERMISSION_REQUIRED
            current.availability == AndroidLocationAvailability.LOCATION_DISABLED -> HostLocationStatus.LOCATION_DISABLED
            current.availability == AndroidLocationAvailability.UNAVAILABLE -> HostLocationStatus.UNAVAILABLE
            locationPageVisible && locationAttempted && locationPreview == null -> HostLocationStatus.UNAVAILABLE
            fix == null -> HostLocationStatus.SEARCHING
            age != null && age > 30_000L -> HostLocationStatus.STALE
            else -> HostLocationStatus.LOCATED
        }
        val sentAge = locationReporting?.lastSentAt?.let { SystemClock.elapsedRealtime() - it }
        val sharing = when {
            !sharingConnected -> HostLocationSharingStatus.NOT_CONNECTED
            locationReporting?.requested != true -> HostLocationSharingStatus.WAITING_FOR_PHONE
            status != HostLocationStatus.LOCATED || sentAge == null || sentAge !in 0..30_000L -> HostLocationSharingStatus.WAITING_FOR_FIX
            else -> HostLocationSharingStatus.PROVIDING
        }
        val showCoordinates = status == HostLocationStatus.LOCATED || status == HostLocationStatus.STALE
        return HostLocationUiState(status, fix?.provider ?: HostLocationProvider.UNKNOWN,
            fix?.accuracyMeters, age?.div(1_000L), sharing,
            latitudeDegrees = fix?.latitudeDegrees.takeIf { showCoordinates },
            longitudeDegrees = fix?.longitudeDegrees.takeIf { showCoordinates })
    }

    fun refreshDaytimeRunningLight(): DaytimeRunningLightCommandResult =
        daytimeRunningLight.refresh()

    fun setDaytimeRunningLightEnabled(enabled: Boolean): DaytimeRunningLightCommandResult =
        daytimeRunningLight.setEnabled(enabled)


    fun inspectProjectionController(): Boolean = maintenance.inspect()

    fun canRestoreOriginalProjectionController(): Boolean {
        val state = maintenance.snapshot()
        return canRestoreOriginalProjectionController(
            projectionPhase = projectionPhase(),
            loading = state.loading,
            snapshot = state.snapshot,
        )
    }

    fun canRepairProjectionController(): Boolean =
        maintenance.canRepairProjectionController(projectionPhase())

    fun repairProjectionController(sourceMethod: ConnectionMethodKey): Boolean =
        maintenance.repairIfAllowed(projectionPhase(), sourceMethod)

    fun restoreOriginalProjectionController(): Boolean =
        maintenance.restoreOriginalIfAllowed(projectionPhase())

    fun submitMaintenance(
        command: HostMaintenanceCommand,
        selectedMethod: ConnectionMethodKey? = null,
        onRepairRequested: () -> Unit = {},
        onRestoreRequested: () -> Unit,
        onExitRequested: () -> Unit,
        onExternalActivityFailure: (Throwable) -> Unit,
    ) {
        when (command) {
            HostMaintenanceCommand.OpenLanguageSettings ->
                openActivity(Intent(Settings.ACTION_LOCALE_SETTINGS), onExternalActivityFailure)

            HostMaintenanceCommand.OpenBluetoothSettings ->
                openActivity(
                    Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                    onExternalActivityFailure,
                )
            HostMaintenanceCommand.OpenWifiSettings -> openWifiSettings(onExternalActivityFailure)
            HostMaintenanceCommand.OpenLocationSettings ->
                openActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), onExternalActivityFailure, inCurrentTask = true)
            HostMaintenanceCommand.OpenHotspotSettings -> {
                openActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS), inCurrentTask = true, onFailure = { error ->
                    if (error is ActivityNotFoundException) {
                        openActivity(Intent(Settings.ACTION_SETTINGS), onExternalActivityFailure, inCurrentTask = true)
                    } else onExternalActivityFailure(error)
                })
            }
            HostMaintenanceCommand.OpenApplicationSettings ->
                openActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:${context.packageName}"),
                    ),
                    onExternalActivityFailure,
                )
            HostMaintenanceCommand.RefreshProjectionControllerMaintenance ->
                inspectProjectionController()
            HostMaintenanceCommand.RepairProjectionController ->
                if (selectedMethod != null) onRepairRequested()
            HostMaintenanceCommand.RestoreOriginalProjectionController ->
                onRestoreRequested()
            HostMaintenanceCommand.ExitApplication ->
                onExitRequested()
            HostMaintenanceCommand.EnableMicrophone,
            HostMaintenanceCommand.EnableNotificationControls,
            HostMaintenanceCommand.CheckAppUpdate,
            HostMaintenanceCommand.DownloadAppUpdate,
            HostMaintenanceCommand.InstallAppUpdate,
            HostMaintenanceCommand.OpenHeadUnitCheck -> Unit // Handled by the host window owner.
        }
    }

    override fun close() {
        setLocationPageVisible(false, false)
        audioSamplePlayer.close()
        synchronized(lock) {
            if (closed) return
            closed = true
            observers.clear()
        }
        sourceObservations.forEach(Closeable::close)
    }

    private fun publish() {
        val subscribers = synchronized(lock) {
            if (closed) return
            observers.toList()
        }
        subscribers.forEach { observer ->
            runCatching(observer)
        }
    }

    private fun openActivity(
        intent: Intent,
        onFailure: (Throwable) -> Unit,
        inCurrentTask: Boolean = false,
    ) {
        runCatching {
            if (!inCurrentTask || context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure(onFailure)
    }

    private fun openWifiSettings(onFailure: (Throwable) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                context.startActivity(Intent(Settings.Panel.ACTION_WIFI))
                return
            } catch (_: ActivityNotFoundException) {
                // Some head units expose a full settings page but no panel activity.
            } catch (error: SecurityException) {
                onFailure(error)
                return
            }
        }
        openActivity(Intent(Settings.ACTION_WIFI_SETTINGS), onFailure)
    }
}
